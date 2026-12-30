package io.github.natank25.actions.graphs

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.ui.DateFormats
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.time.Duration
import java.time.Instant
import javax.swing.JScrollPane
import javax.swing.JViewport
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.ToolTipManager
import kotlin.math.pow

/**
 * A run's [RunTimeline] as a Gantt chart: one row per job, its wait for a runner lighter than its work, its steps
 * under it when expanded. Click selects a job (its arrow expands it), double-click or Enter opens it, Ctrl+wheel
 * stretches the time axis. While the run goes on, it grows every second and shows a "now" line. Put it in a scroll
 * pane.
 */
class TimelineView(
    private val onSelect: (WorkflowJob?) -> Unit,
    private val onOpen: (WorkflowJob) -> Unit,
    private val clock: () -> Instant = Instant::now,
) : JBPanelWithEmptyText(), Scrollable {
    /** A painted row: a job, or one of its steps. */
    internal sealed class Line {
        abstract val job: JobRow

        data class Job(override val job: JobRow) : Line()
        data class Step(override val job: JobRow, val index: Int) : Line()
    }

    private var run: WorkflowRun? = null
    private var jobs: List<WorkflowJob> = emptyList()
    internal var timeline: RunTimeline? = null
        private set
    internal var lines: List<Line> = emptyList()
        private set

    /** Jobs shown with their steps; jobs seen before keep the user's choice. */
    private val expanded = HashSet<Long>()
    private val seen = HashSet<Long>()

    var selectedJobId: Long? = null
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    /** Jobs drawn as the run's critical path. */
    var highlighted: Set<Long> = emptySet()
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    /** How much wider than the visible area the time axis is; 1 fits it. */
    internal var zoom: Double = 1.0
        private set

    private val ticker = Timer(1000) { if (timeline?.now != null) rebuild() }

    init {
        isOpaque = true
        isFocusable = true
        background = UIUtil.getListBackground()
        ToolTipManager.sharedInstance().registerComponent(this)
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                requestFocusInWindow()
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val line = lineAt(e.y) ?: return onSelect(null)
                if (line is Line.Job && e.x < arrowWidth() && line.job.steps.isNotEmpty()) toggle(line.job.job.id)
                onSelect(line.job.job)
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e) && e.x >= arrowWidth()) lineAt(e.y)?.let { onOpen(it.job.job) }
            }

            override fun mouseWheelMoved(e: MouseWheelEvent) {
                if (!(e.isControlDown || e.isMetaDown)) {
                    val scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, this@TimelineView)
                    scrollPane?.dispatchEvent(SwingUtilities.convertMouseEvent(this@TimelineView, e, scrollPane))
                    return
                }
                zoomAround(zoom * 1.1.pow(-e.preciseWheelRotation), e.x)
            }
        }
        addMouseListener(mouse)
        addMouseWheelListener(mouse)
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                val rows = lines.filterIsInstance<Line.Job>().map { it.job }
                val index = rows.indexOfFirst { it.job.id == selectedJobId }
                when (e.keyCode) {
                    KeyEvent.VK_DOWN -> rows.getOrNull(index + 1)?.let { onSelect(it.job) }
                    KeyEvent.VK_UP -> rows.getOrNull(if (index < 0) 0 else index - 1)?.let { onSelect(it.job) }
                    KeyEvent.VK_RIGHT -> rows.getOrNull(index)?.let { if (it.job.id !in expanded) toggle(it.job.id) }
                    KeyEvent.VK_LEFT -> rows.getOrNull(index)?.let { if (it.job.id in expanded) toggle(it.job.id) }
                    KeyEvent.VK_ENTER -> rows.getOrNull(index)?.let { onOpen(it.job) }
                    else -> return
                }
                e.consume()
            }
        })
    }

    /** Shows [jobs] of [run]; a new run starts with its unfinished and failed jobs expanded. */
    fun show(run: WorkflowRun?, jobs: List<WorkflowJob>?) {
        if (run?.id != this.run?.id) {
            expanded.clear()
            seen.clear()
            zoom = 1.0
        }
        this.run = run
        this.jobs = jobs.orEmpty()
        for (job in this.jobs) {
            if (seen.add(job.id) && (!job.state.finished || job.state == RunState.FAILURE)) expanded += job.id
        }
        rebuild()
    }

    internal fun toggle(jobId: Long) {
        if (!expanded.remove(jobId)) expanded += jobId
        rebuild()
    }

    private fun rebuild() {
        val timeline = RunTimeline.of(run, jobs, clock())
        this.timeline = timeline
        lines = timeline?.rows.orEmpty().flatMap { row ->
            listOf(Line.Job(row)) + if (row.job.id in expanded) row.steps.indices.map { Line.Step(row, it) } else emptyList()
        }
        emptyText.text = when {
            timeline != null -> ""
            run == null -> MyMessageBundle.message("actions.jobs.select")
            else -> MyMessageBundle.message("actions.timeline.empty")
        }
        if (timeline?.now != null) ticker.start() else ticker.stop()
        revalidate()
        repaint()
    }

    override fun addNotify() {
        super.addNotify()
        if (timeline?.now != null) ticker.start()
    }

    override fun removeNotify() {
        ticker.stop()
        super.removeNotify()
    }

    // Geometry, in pixels of this component.

    private fun rowHeight() = JBUI.scale(22)
    private fun headerHeight() = JBUI.scale(24)
    private fun arrowWidth() = JBUI.scale(20)
    private fun stepIndent() = JBUI.scale(18)

    /** The names' column: wide enough for the longest name, at most a third of the width. */
    private fun labelWidth(): Int {
        val metrics = getFontMetrics(font)
        val longest = lines.maxOfOrNull { line ->
            metrics.stringWidth(name(line)) + if (line is Line.Step) stepIndent() else 0
        } ?: 0
        val wanted = arrowWidth() + JBUI.scale(20) + longest + JBUI.scale(12)
        return wanted.coerceIn(JBUI.scale(120), maxOf(JBUI.scale(120), visibleWidth() / 3))
    }

    private fun visibleWidth(): Int = (parent as? JViewport)?.width?.takeIf { it > 0 } ?: width.takeIf { it > 0 } ?: JBUI.scale(600)

    private fun plotLeft() = labelWidth() + JBUI.scale(8)

    private fun plotWidth(): Int = (maxOf(visibleWidth(), (visibleWidth() * zoom).toInt()) - plotLeft() - JBUI.scale(60)).coerceAtLeast(JBUI.scale(40))

    internal fun xOf(offset: Duration): Int {
        val length = timeline?.length?.takeIf { it > Duration.ZERO } ?: Duration.ofSeconds(1)
        return plotLeft() + (plotWidth() * (offset.toMillis().toDouble() / length.toMillis())).toInt()
    }

    internal fun lineAt(y: Int): Line? {
        if (y < headerHeight()) return null
        return lines.getOrNull((y - headerHeight()) / rowHeight())
    }

    private fun name(line: Line): String = when (line) {
        is Line.Job -> line.job.job.name
        is Line.Step -> line.job.steps[line.index].step.name
    }

    private fun zoomAround(value: Double, anchorX: Int) {
        val newZoom = value.coerceIn(1.0, MAX_ZOOM)
        if (newZoom == zoom) return
        val viewport = parent as? JViewport
        val before = viewport?.viewPosition ?: Point()
        val fraction = ((anchorX - plotLeft()).toDouble() / plotWidth()).coerceIn(0.0, 1.0)
        val onScreen = anchorX - before.x
        zoom = newZoom
        revalidate()
        if (viewport != null) {
            viewport.validate()
            val x = (plotLeft() + fraction * plotWidth() - onScreen).toInt().coerceIn(0, (preferredSize.width - viewport.width).coerceAtLeast(0))
            viewport.viewPosition = Point(x, before.y)
        }
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val width = maxOf(visibleWidth(), (visibleWidth() * zoom).toInt())
        return Dimension(width, headerHeight() + lines.size * rowHeight() + JBUI.scale(8))
    }

    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        if (orientation == SwingConstants.VERTICAL) rowHeight() else JBUI.scale(20)
    override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) =
        if (orientation == SwingConstants.VERTICAL) visibleRect.height else visibleRect.width
    override fun getScrollableTracksViewportWidth() = zoom <= 1.0
    override fun getScrollableTracksViewportHeight() = false

    // Painting.

    override fun paintComponent(g: Graphics) {
        super.paintComponent(g)
        val timeline = timeline ?: return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            paintAxis(g2, timeline)
            lines.forEachIndexed { index, line -> paintLine(g2, line, headerHeight() + index * rowHeight()) }
            timeline.now?.let { now ->
                val x = xOf(now)
                g2.color = NOW_COLOR
                g2.stroke = BasicStroke(JBUI.scale(1).toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f,
                    floatArrayOf(JBUI.scale(3).toFloat(), JBUI.scale(3).toFloat()), 0f)
                g2.drawLine(x, headerHeight() - JBUI.scale(4), x, headerHeight() + lines.size * rowHeight())
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintAxis(g: Graphics2D, timeline: RunTimeline) {
        val step = RunTimeline.tickStep(timeline.length, plotWidth(), JBUI.scale(70))
        g.font = JBFont.small()
        val metrics = g.fontMetrics
        val bottom = headerHeight() + lines.size * rowHeight()
        var t = Duration.ZERO
        while (t <= timeline.length) {
            val x = xOf(t)
            g.color = GRID_COLOR
            g.drawLine(x, headerHeight() - JBUI.scale(4), x, bottom)
            g.color = NamedColorUtil.getInactiveTextColor()
            g.drawString(RunTimeline.text(t), x + JBUI.scale(3), headerHeight() - JBUI.scale(8) - metrics.descent + metrics.ascent / 2)
            t += step
        }
        g.color = GRID_COLOR
        g.drawLine(0, headerHeight() - 1, width, headerHeight() - 1)
    }

    private fun paintLine(g: Graphics2D, line: Line, top: Int) {
        val height = rowHeight()
        val selected = line.job.job.id == selectedJobId
        if (selected) {
            g.color = UIUtil.getListSelectionBackground(hasFocus())
            g.fillRect(0, top, width, height)
        }
        val textColor = if (selected) UIUtil.getListSelectionForeground(hasFocus()) else UIUtil.getListForeground()
        val metrics = getFontMetrics(font)
        val baseline = top + (height + metrics.ascent - metrics.descent) / 2
        val iconY = top + (height - JBUI.scale(16)) / 2
        val labelRight = labelWidth()
        when (line) {
            is Line.Job -> {
                val row = line.job
                if (row.steps.isNotEmpty()) {
                    val arrow = if (row.job.id in expanded) AllIcons.General.ChevronDown else AllIcons.General.ChevronRight
                    arrow.paintIcon(this, g, JBUI.scale(2), iconY)
                }
                ActionsPanel.stateIcon(row.job.state).paintIcon(this, g, arrowWidth(), iconY)
                g.font = if (row.job.id in highlighted) font.deriveFont(java.awt.Font.BOLD) else font
                g.color = textColor
                drawClipped(g, row.job.name, arrowWidth() + JBUI.scale(20), baseline, labelRight)
                paintBars(g, row.queued, row.running, row.job.state, top, height, JBUI.scale(5), row.job.id in highlighted, selected)
            }
            is Line.Step -> {
                val stepRow = line.job.steps[line.index]
                val x = arrowWidth() + stepIndent()
                ActionsPanel.stateIcon(stepRow.step.state).paintIcon(this, g, x, iconY)
                g.font = if (line.index == line.job.slowestStep) font.deriveFont(java.awt.Font.BOLD) else font
                g.color = if (selected) textColor else NamedColorUtil.getInactiveTextColor()
                drawClipped(g, stepRow.step.name, x + JBUI.scale(20), baseline, labelRight)
                paintBars(g, null, stepRow.span, stepRow.step.state, top, height, JBUI.scale(7), false, selected)
            }
        }
    }

    private fun paintBars(g: Graphics2D, queued: Span?, running: Span?, state: RunState, top: Int, height: Int, inset: Int,
                          critical: Boolean, selected: Boolean) {
        val y = top + inset
        val h = height - 2 * inset
        val arc = JBUI.scale(4)
        queued?.let {
            val x1 = xOf(it.start)
            g.color = QUEUED_COLOR
            g.fillRoundRect(x1, y, maxOf(xOf(it.end) - x1, JBUI.scale(2)), h, arc, arc)
        }
        val span = running ?: return
        val x1 = xOf(span.start)
        val w = maxOf(xOf(span.end) - x1, JBUI.scale(2))
        g.color = toneColor(StateTone.of(state))
        g.fillRoundRect(x1, y, w, h, arc, arc)
        if (critical) {
            g.color = CRITICAL_COLOR
            g.stroke = BasicStroke(JBUI.scale(2).toFloat())
            g.drawRoundRect(x1, y, w, h, arc, arc)
            g.stroke = BasicStroke(1f)
        }
        if (span.length > Duration.ZERO) {
            g.font = JBFont.small()
            g.color = if (selected) UIUtil.getListSelectionForeground(hasFocus()) else NamedColorUtil.getInactiveTextColor()
            val metrics = g.fontMetrics
            g.drawString(RunTimeline.text(span.length), x1 + w + JBUI.scale(4), top + (height + metrics.ascent - metrics.descent) / 2)
        }
    }

    private fun drawClipped(g: Graphics2D, text: String, x: Int, baseline: Int, right: Int) {
        val metrics = g.fontMetrics
        val available = right - x
        if (available <= 0) return
        var shown = text
        if (metrics.stringWidth(shown) > available) {
            while (shown.isNotEmpty() && metrics.stringWidth("$shown…") > available) shown = shown.dropLast(1)
            shown = "$shown…"
        }
        g.drawString(shown, x, baseline)
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val line = lineAt(event.y) ?: return null
        val esc = StringUtil::escapeXmlEntities
        val texts = DateFormats.texts
        val parts = mutableListOf<String>()
        when (line) {
            is Line.Job -> {
                val job = line.job.job
                parts += "<b>${esc(job.name)}</b> · ${esc(ActionsPanel.stateText(job.state))}"
                line.job.queued?.let { parts += MyMessageBundle.message("actions.timeline.queued", RunTimeline.text(it.length)) }
                line.job.running?.let { parts += MyMessageBundle.message("actions.timeline.running", RunTimeline.text(it.length)) }
                job.startedAt?.let { parts += MyMessageBundle.message("actions.timeline.started", texts.time(it)) }
                job.completedAt?.let { parts += MyMessageBundle.message("actions.timeline.ended", texts.time(it)) }
            }
            is Line.Step -> {
                val row = line.job.steps[line.index]
                parts += "<b>${esc(row.step.name)}</b> · ${esc(ActionsPanel.stateText(row.step.state))}"
                row.span?.let { parts += MyMessageBundle.message("actions.timeline.running", RunTimeline.text(it.length)) }
                if (line.index == line.job.slowestStep) parts += MyMessageBundle.message("actions.timeline.slowest")
                row.step.startedAt?.let { parts += MyMessageBundle.message("actions.timeline.started", texts.time(it)) }
                row.step.completedAt?.let { parts += MyMessageBundle.message("actions.timeline.ended", texts.time(it)) }
            }
        }
        if (line.job.running?.ongoing == true) parts += MyMessageBundle.message("actions.timeline.ongoing")
        return "<html>" + parts.joinToString("<br>") + "</html>"
    }

    companion object {
        private const val MAX_ZOOM = 50.0

        private val GRID_COLOR: Color = JBColor.namedColor("Borders.color", JBColor(0xEBECF0, 0x393B40))
        private val QUEUED_COLOR = JBColor(Color(0x81, 0x85, 0x94, 0x55), Color(0xCE, 0xD0, 0xD6, 0x40))
        private val NOW_COLOR = JBColor(0x3574F0, 0x548AF7)
        private val CRITICAL_COLOR = JBColor(0x1F2329, 0xF0F1F2)

        /** The state icons' colors (the new UI's run icons). */
        fun toneColor(tone: StateTone): Color = when (tone) {
            StateTone.SUCCESS -> JBColor(0x55A76A, 0x57965C)
            StateTone.FAILURE -> JBColor(0xE55765, 0xDB5C5C)
            StateTone.RUNNING -> JBColor(0x3574F0, 0x548AF7)
            StateTone.WAITING -> JBColor(0xFFAF0F, 0xF2C55C)
            StateTone.MUTED -> JBColor(0x818594, 0x6F737A)
        }
    }
}
