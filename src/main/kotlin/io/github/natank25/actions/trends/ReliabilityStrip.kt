package io.github.natank25.actions.trends

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.actions.graphs.StateTone
import io.github.natank25.actions.graphs.TimelineView
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowRun
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import kotlin.math.roundToInt

/**
 * Each job's [JobHistory] as a row: its name, how often it failed, "flaky" when it failed and passed on the same
 * commit, and one square per run (oldest left) colored by its result; split red over green when it passed on a
 * retry, an outline when the job wasn't in the run. A click selects the run.
 */
class ReliabilityStrip(private val onSelect: (WorkflowRun) -> Unit) : JComponent() {
    internal var histories: List<JobHistory> = emptyList()
        private set

    var selectedRunId: Long? = null
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    init {
        isOpaque = true
        ToolTipManager.sharedInstance().registerComponent(this)
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) resultAt(e.x, e.y)?.let { onSelect(it.second.run) }
            }
        })
    }

    fun show(histories: List<JobHistory>) {
        this.histories = histories
        revalidate()
        repaint()
    }

    private fun rowHeight() = JBUI.scale(22)
    private fun headerHeight() = JBUI.scale(26)
    private fun nameWidth() = JBUI.scale(200)
    private fun rateWidth() = JBUI.scale(110)
    private fun squaresLeft() = nameWidth() + rateWidth()
    private fun square() = JBUI.scale(12)
    private fun pitch() = JBUI.scale(15)

    override fun getPreferredSize(): Dimension {
        val runs = histories.maxOfOrNull { it.results.size } ?: 0
        return Dimension(squaresLeft() + runs * pitch() + JBUI.scale(16), headerHeight() + histories.size * rowHeight() + JBUI.scale(8))
    }

    /** The job and its result in one run under the point. */
    internal fun resultAt(x: Int, y: Int): Pair<JobHistory, JobResult>? {
        if (y < headerHeight() || x < squaresLeft()) return null
        val history = histories.getOrNull((y - headerHeight()) / rowHeight()) ?: return null
        val result = history.results.getOrNull((x - squaresLeft()) / pitch()) ?: return null
        return history to result
    }

    override fun paintComponent(g: Graphics) {
        g.color = UIUtil.getPanelBackground()
        g.fillRect(0, 0, width, height)
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.font = JBFont.label().asBold()
            g2.color = UIUtil.getLabelForeground()
            g2.drawString(MyMessageBundle.message("actions.trends.reliability"), JBUI.scale(8), headerHeight() - JBUI.scale(9))
            if (histories.isEmpty()) {
                g2.font = JBFont.small()
                g2.color = NamedColorUtil.getInactiveTextColor()
                g2.drawString(MyMessageBundle.message("actions.trends.no.jobs"), squaresLeft(), headerHeight() - JBUI.scale(9))
            }
            histories.forEachIndexed { row, history -> paintRow(g2, history, headerHeight() + row * rowHeight()) }
        } finally {
            g2.dispose()
        }
    }

    private fun paintRow(g: Graphics2D, history: JobHistory, top: Int) {
        val metrics = getFontMetrics(JBFont.label())
        val baseline = top + (rowHeight() + metrics.ascent - metrics.descent) / 2
        g.font = JBFont.label()
        g.color = UIUtil.getLabelForeground()
        var name = history.key
        while (name.length > 1 && metrics.stringWidth(name) > nameWidth() - JBUI.scale(16)) name = name.dropLast(2) + "…"
        g.drawString(name, JBUI.scale(8), baseline)
        g.font = JBFont.small()
        val rate = history.failureRate?.let { MyMessageBundle.message("actions.trends.failed.rate", (it * 100).roundToInt()) } ?: "—"
        g.color = if ((history.failureRate ?: 0.0) > 0) TimelineView.toneColor(StateTone.FAILURE) else NamedColorUtil.getInactiveTextColor()
        g.drawString(rate, nameWidth(), baseline)
        if (history.flaky) {
            val flaky = MyMessageBundle.message("actions.trends.flaky")
            val x = nameWidth() + g.fontMetrics.stringWidth(rate) + JBUI.scale(8)
            g.color = TimelineView.toneColor(StateTone.WAITING)
            g.drawString(flaky, x, baseline)
        }
        val size = square()
        val y = top + (rowHeight() - size) / 2
        val arc = JBUI.scale(3)
        history.results.forEachIndexed { i, result ->
            val x = squaresLeft() + i * pitch()
            val state = result.state
            when {
                !result.loaded || state == null -> {
                    g.color = EMPTY_COLOR
                    g.drawRoundRect(x, y, size - 1, size - 1, arc, arc)
                }
                result.passedOnRetry -> {
                    g.color = TimelineView.toneColor(StateTone.SUCCESS)
                    g.fillRoundRect(x, y, size, size, arc, arc)
                    g.color = TimelineView.toneColor(StateTone.FAILURE)
                    g.fillRoundRect(x, y, size, size / 2, arc, arc)
                    g.fillRect(x, y + size / 4, size, size / 4)
                }
                else -> {
                    g.color = TimelineView.toneColor(StateTone.of(state))
                    g.fillRoundRect(x, y, size, size, arc, arc)
                }
            }
            if (result.run.id == selectedRunId) {
                g.color = JBUI.CurrentTheme.Focus.focusColor()
                g.drawRoundRect(x - 2, y - 2, size + 3, size + 3, arc, arc)
            }
        }
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val (history, result) = resultAt(event.x, event.y) ?: return null
        val run = result.run
        val esc = StringUtil::escapeXmlEntities
        val state = when {
            !result.loaded -> MyMessageBundle.message("actions.trends.tooltip.loading")
            result.state == null -> MyMessageBundle.message("actions.trends.not.in.run")
            result.passedOnRetry -> MyMessageBundle.message("actions.trends.passed.on.retry", result.attempts.size)
            else -> ActionsPanel.stateText(result.state!!)
        }
        val lines = mutableListOf("<b>${esc(history.key)}</b> · ${esc(run.workflow)} #${run.number}", esc(state))
        if (run.id in history.flakyRuns && !result.passedOnRetry) lines += MyMessageBundle.message("actions.trends.flaky.commit")
        return "<html>" + lines.joinToString("<br>") + "</html>"
    }

    private companion object {
        val EMPTY_COLOR = JBColor(0xC9CCD6, 0x4E5157)
    }

    /** For tests: the state shown for [runId] in the row of [key]. */
    internal fun stateOf(key: String, runId: Long): RunState? =
        histories.firstOrNull { it.key == key }?.results?.firstOrNull { it.run.id == runId }?.state
}
