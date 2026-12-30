package io.github.natank25.actions.trends

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.graphs.RunTimeline
import io.github.natank25.actions.graphs.StateTone
import io.github.natank25.actions.graphs.TimelineView
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.ui.DateFormats
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Path2D
import java.time.Duration
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager

/**
 * A workflow's [TrendSeries] as two charts on one axis of runs (oldest left): each run's total time, a point colored
 * by its result (hollow when cancelled or skipped) and the median as a dashed line; under it, one line per job of
 * [jobs], with a legend. Hover tells a run's times, a click selects it ([onSelect]).
 */
class TrendChart(private val onSelect: (WorkflowRun) -> Unit) : JComponent() {
    internal var series: TrendSeries = TrendSeries(emptyList(), null, emptyList())
        private set

    /** The jobs drawn as lines, in [TrendSeries.jobKeys]'s order. */
    var jobs: List<String> = emptyList()
        set(value) {
            field = value
            repaint()
        }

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
                if (SwingUtilities.isLeftMouseButton(e)) pointAt(e.x)?.let { onSelect(it.run) }
            }
        })
    }

    fun show(series: TrendSeries) {
        this.series = series
        repaint()
    }

    // Geometry.

    private fun left() = JBUI.scale(56)
    private fun right() = width - JBUI.scale(16)
    private fun totalTop() = JBUI.scale(28)
    private fun plotHeight() = JBUI.scale(130)
    private fun jobsTop() = totalTop() + plotHeight() + JBUI.scale(44)
    private fun legendTop() = jobsTop() + plotHeight() + JBUI.scale(14)

    override fun getPreferredSize() = Dimension(JBUI.scale(480), legendTop() + JBUI.scale(18) * legendRows() + JBUI.scale(8))

    private fun legendRows(): Int = if (jobs.isEmpty()) 1 else (jobs.size + 2) / 3

    internal fun xOf(index: Int): Int {
        val count = series.points.size
        if (count <= 1) return (left() + right()) / 2
        return left() + ((right() - left()) * index.toDouble() / (count - 1)).toInt()
    }

    /** The run nearest to [x], within half the space between two runs. */
    internal fun pointAt(x: Int): RunPoint? {
        val points = series.points
        if (points.isEmpty()) return null
        val index = points.indices.minBy { kotlin.math.abs(xOf(it) - x) }
        val reach = if (points.size <= 1) JBUI.scale(20) else maxOf(JBUI.scale(6), (xOf(1) - xOf(0)) / 2 + 1)
        return points[index].takeIf { kotlin.math.abs(xOf(index) - x) <= reach }
    }

    private fun yOf(value: Duration, max: Duration, top: Int): Int =
        top + plotHeight() - (plotHeight() * value.toMillis().toDouble() / max.toMillis().coerceAtLeast(1)).toInt()

    // Painting.

    override fun paintComponent(g: Graphics) {
        g.color = UIUtil.getPanelBackground()
        g.fillRect(0, 0, width, height)
        if (series.points.isEmpty()) return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            paintSelection(g2)
            paintTotals(g2)
            paintJobs(g2)
            paintLegend(g2)
        } finally {
            g2.dispose()
        }
    }

    private fun paintSelection(g: Graphics2D) {
        val index = series.points.indexOfFirst { it.run.id == selectedRunId }.takeIf { it >= 0 } ?: return
        g.color = SELECTION_COLOR
        val x = xOf(index)
        g.fillRect(x - JBUI.scale(5), totalTop(), JBUI.scale(10), jobsTop() + plotHeight() - totalTop())
    }

    private fun axis(g: Graphics2D, top: Int, max: Duration, title: String) {
        g.font = JBFont.label().asBold()
        g.color = UIUtil.getLabelForeground()
        g.drawString(title, left(), top - JBUI.scale(10))
        g.font = JBFont.small()
        val metrics = g.fontMetrics
        val step = RunTimeline.tickStep(max, plotHeight(), JBUI.scale(28))
        var t = Duration.ZERO
        while (t <= max) {
            val y = yOf(t, max, top)
            g.color = GRID_COLOR
            g.drawLine(left(), y, right(), y)
            g.color = NamedColorUtil.getInactiveTextColor()
            val text = RunTimeline.text(t)
            g.drawString(text, left() - JBUI.scale(6) - metrics.stringWidth(text), y + metrics.ascent / 2 - 1)
            t += step
        }
    }

    /** The top of the scale: a little over the largest value, so points don't touch the top. */
    private fun scaleTop(values: List<Duration>): Duration =
        (values.maxOrNull() ?: Duration.ofMinutes(1)).multipliedBy(11).dividedBy(10).coerceAtLeast(Duration.ofSeconds(10))

    private fun paintTotals(g: Graphics2D) {
        val max = scaleTop(series.points.mapNotNull { it.total })
        axis(g, totalTop(), max, MyMessageBundle.message("actions.trends.total"))
        series.median?.let { median ->
            val y = yOf(median, max, totalTop())
            g.color = NamedColorUtil.getInactiveTextColor()
            g.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(4f, 4f), 0f)
            g.drawLine(left(), y, right(), y)
            g.font = JBFont.small()
            val text = MyMessageBundle.message("actions.trends.median", RunTimeline.text(median))
            g.drawString(text, right() - g.fontMetrics.stringWidth(text), y - JBUI.scale(3))
        }
        g.stroke = BasicStroke(JBUIScale.scale(1.5f))
        g.color = LINE_COLOR
        line(g, series.points.mapIndexed { i, p -> p.total?.takeIf { p.counted }?.let { i to yOf(it, max, totalTop()) } })
        val r = JBUI.scale(4)
        series.points.forEachIndexed { i, point ->
            val total = point.total ?: return@forEachIndexed
            val x = xOf(i)
            val y = yOf(total, max, totalTop())
            g.color = TimelineView.toneColor(StateTone.of(point.run.state))
            if (point.counted) g.fillOval(x - r, y - r, 2 * r, 2 * r) else g.drawOval(x - r, y - r, 2 * r, 2 * r)
        }
    }

    private fun paintJobs(g: Graphics2D) {
        val max = scaleTop(series.points.flatMap { p -> jobs.mapNotNull { p.perJob[it] } })
        axis(g, jobsTop(), max, MyMessageBundle.message("actions.trends.jobs"))
        g.stroke = BasicStroke(JBUIScale.scale(1.5f))
        jobs.forEachIndexed { j, key ->
            g.color = jobColor(j)
            val points = series.points.mapIndexed { i, p -> p.perJob[key]?.let { i to yOf(it, max, jobsTop()) } }
            line(g, points)
            val r = JBUI.scale(2)
            points.filterNotNull().forEach { (i, y) -> g.fillOval(xOf(i) - r, y - r, 2 * r, 2 * r) }
        }
    }

    /** A line through the points, broken where one is missing. */
    private fun line(g: Graphics2D, points: List<Pair<Int, Int>?>) {
        var path: Path2D.Double? = null
        for (point in points) {
            if (point == null) {
                path?.let(g::draw)
                path = null
                continue
            }
            val (i, y) = point
            path = (path ?: Path2D.Double().apply { moveTo(xOf(i).toDouble(), y.toDouble()) }).apply { lineTo(xOf(i).toDouble(), y.toDouble()) }
        }
        path?.let(g::draw)
    }

    private fun paintLegend(g: Graphics2D) {
        g.font = JBFont.small()
        val metrics = g.fontMetrics
        if (jobs.isEmpty()) {
            g.color = NamedColorUtil.getInactiveTextColor()
            g.drawString(MyMessageBundle.message("actions.trends.no.jobs"), left(), legendTop() + metrics.ascent)
            return
        }
        val columnWidth = (right() - left()) / 3
        jobs.forEachIndexed { j, key ->
            val x = left() + (j % 3) * columnWidth
            val y = legendTop() + (j / 3) * JBUI.scale(18)
            g.color = jobColor(j)
            g.fillRoundRect(x, y + JBUI.scale(3), JBUI.scale(10), JBUI.scale(10), JBUI.scale(3), JBUI.scale(3))
            g.color = UIUtil.getLabelForeground()
            var text = key
            val available = columnWidth - JBUI.scale(20)
            while (text.length > 1 && metrics.stringWidth(text) > available) text = text.dropLast(2) + "…"
            g.drawString(text, x + JBUI.scale(16), y + metrics.ascent + JBUI.scale(1))
        }
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val point = pointAt(event.x) ?: return null
        val run = point.run
        val esc = StringUtil::escapeXmlEntities
        val lines = mutableListOf("<b>${esc(run.workflow)} #${run.number}</b> ${esc(run.title)}")
        lines += listOfNotNull(run.branch?.let(esc), DateFormats.texts.prettyDateTime(run.createdAt)).joinToString(" · ")
        point.total?.let { lines += MyMessageBundle.message("actions.trends.tooltip.total", RunTimeline.text(it)) }
        point.queued?.takeIf { !it.isZero }?.let { lines += MyMessageBundle.message("actions.trends.tooltip.queued", RunTimeline.text(it)) }
        jobs.forEach { key -> point.perJob[key]?.let { lines += "${esc(key)}: ${RunTimeline.text(it)}" } }
        if (point.jobs == null) lines += MyMessageBundle.message("actions.trends.tooltip.loading")
        return "<html>" + lines.joinToString("<br>") + "</html>"
    }

    companion object {
        private val GRID_COLOR: Color = JBColor.namedColor("Borders.color", JBColor(0xEBECF0, 0x393B40))
        private val LINE_COLOR = JBColor(0xA8ADBD, 0x5A5D63)
        private val SELECTION_COLOR = JBColor(Color(0x35, 0x74, 0xF0, 0x30), Color(0x54, 0x8A, 0xF7, 0x40))

        /** Colors for jobs, not states: told apart from each other, in light and dark. */
        private val PALETTE = listOf(
            JBColor(0x3574F0, 0x548AF7), JBColor(0xD9822B, 0xE5A158), JBColor(0x8F5CDB, 0xA57BEB),
            JBColor(0x0E8F8F, 0x2BB3B3), JBColor(0xC94F8C, 0xE27BAE), JBColor(0x7D8F2B, 0xA3B54A),
        )

        fun jobColor(index: Int): Color = PALETTE[index % PALETTE.size]
    }
}
