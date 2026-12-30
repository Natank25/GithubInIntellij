package io.github.natank25.actions.graphs

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.CubicCurve2D
import java.awt.geom.RoundRectangle2D
import java.time.Duration
import java.time.Instant
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.ToolTipManager
import io.github.natank25.ui.ZoomPan

/**
 * Draws a [JobGraph] left to right like GitHub's run summary: a card per job with its state and time, a matrix or
 * reusable workflow as one card that expands to its legs, curves from each job to the jobs needing it, and the
 * critical path in bold. Click selects a job (a group's arrow expands it), double-click opens it; dragging the
 * background pans, Ctrl+wheel zooms. Put it in a scroll pane.
 */
class JobGraphCanvas(
    private val onSelect: (WorkflowJob?) -> Unit,
    private val onOpen: (WorkflowJob) -> Unit,
    private val clock: () -> Instant = Instant::now,
) : JComponent() {
    internal var graph: JobGraph? = null
        private set
    internal var layout: JobGraphLayout = JobGraphLayout.EMPTY
        private set
    private val expanded = HashSet<String>()

    var selectedJobId: Long? = null
        set(value) {
            if (field == value) return
            field = value
            repaint()
        }

    private val zoomPan = ZoomPan(this, { Dimension(layout.width, layout.height) }, { boxAt(it) == null }, MIN_ZOOM, MAX_ZOOM)
    val zoom: Double get() = zoomPan.zoom
    fun setZoom(value: Double) = zoomPan.setZoom(value)
    fun fitZoom(): Double = zoomPan.fitZoom()

    /** Durations of unfinished jobs grow each second. */
    private val ticker = Timer(1000) { repaint() }

    init {
        isOpaque = true
        isFocusable = true
        ToolTipManager.sharedInstance().registerComponent(this)
        addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                requestFocusInWindow()
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val (box, model) = boxAt(e.point)?.let { it to modelPoint(e.point) } ?: return onSelect(null)
                val node = graph?.nodes?.get(box.key) ?: return
                if (node.group && node.jobs.isNotEmpty() && model.y - box.y < JobGraphLayout.NODE_HEIGHT &&
                    model.x >= box.x + box.width - ARROW_ZONE) {
                    toggle(box.key)
                }
                val leg = box.legAt(model.y)?.let { id -> node.jobs.firstOrNull { it.id == id } }
                onSelect(leg ?: node.jobs.firstOrNull { it.id == selectedJobId } ?: node.jobs.firstOrNull())
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount != 2 || !SwingUtilities.isLeftMouseButton(e)) return
                val box = boxAt(e.point) ?: return
                val node = graph?.nodes?.get(box.key) ?: return
                val leg = box.legAt(modelPoint(e.point).y)?.let { id -> node.jobs.firstOrNull { it.id == id } }
                (leg ?: node.jobs.singleOrNull())?.let(onOpen)
            }
        })
    }

    /** Shows [graph]; groups keep their expansion while their run is shown. */
    fun show(graph: JobGraph?, newRun: Boolean) {
        if (newRun) expanded.clear()
        this.graph = graph
        relayout()
        if (graph?.nodes?.values?.any { node -> node.jobs.any { !it.state.finished } } == true) ticker.start() else ticker.stop()
    }

    internal fun toggle(key: String) {
        if (!expanded.remove(key)) expanded += key
        relayout()
    }

    private fun relayout() {
        layout = graph?.let { JobGraphLayout.of(it, expanded) } ?: JobGraphLayout.EMPTY
        revalidate()
        repaint()
    }

    override fun removeNotify() {
        ticker.stop()
        super.removeNotify()
    }

    private fun modelPoint(point: Point): Point {
        val scale = zoomPan.scale()
        return Point((point.x / scale).toInt(), (point.y / scale).toInt())
    }

    internal fun boxAt(point: Point): NodeBox? = modelPoint(point).let { layout.nodeAt(it.x, it.y) }

    override fun getPreferredSize(): Dimension = zoomPan.preferredSize()

    override fun paintComponent(g: Graphics) {
        g.color = UIUtil.getPanelBackground()
        g.fillRect(0, 0, width, height)
        val graph = graph ?: return
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.scale(zoomPan.scale(), zoomPan.scale())
            val critical = graph.criticalPath.zipWithNext().toSet()
            for ((from, to) in layout.edges) paintEdge(g2, layout.boxes.getValue(from), layout.boxes.getValue(to), (from to to) in critical)
            val selectedNode = selectedJobId?.let(graph::nodeOf)?.key
            for (box in layout.boxes.values) paintNode(g2, graph.nodes.getValue(box.key), box, box.key == selectedNode, box.key in graph.criticalPath)
        } finally {
            g2.dispose()
        }
    }

    private fun paintEdge(g: Graphics2D, from: NodeBox, to: NodeBox, critical: Boolean) {
        val x1 = (from.x + from.width).toDouble()
        val y1 = from.y + JobGraphLayout.NODE_HEIGHT / 2.0
        val x2 = to.x.toDouble()
        val y2 = to.y + JobGraphLayout.NODE_HEIGHT / 2.0
        val bend = (x2 - x1) / 2
        g.color = if (critical) CRITICAL_COLOR else EDGE_COLOR
        g.stroke = BasicStroke(if (critical) 2.4f else 1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(CubicCurve2D.Double(x1, y1, x1 + bend, y1, x2 - bend, y2, x2, y2))
        g.fillOval(x2.toInt() - 3, y2.toInt() - 3, 6, 6)
    }

    private fun paintNode(g: Graphics2D, node: GraphNode, box: NodeBox, selected: Boolean, critical: Boolean) {
        val shape = RoundRectangle2D.Double(box.x.toDouble(), box.y.toDouble(), box.width.toDouble(), box.height.toDouble(), ARC, ARC)
        g.color = CARD_BACKGROUND
        g.fill(shape)
        val clip = g.clip
        g.clip(shape)
        g.color = TimelineView.toneColor(StateTone.of(node.state))
        g.fillRect(box.x, box.y, STRIPE, box.height)
        g.clip = clip
        g.color = when {
            selected -> JBUI.CurrentTheme.Focus.focusColor()
            critical -> CRITICAL_COLOR
            else -> CARD_BORDER
        }
        g.stroke = BasicStroke(if (selected || critical) 2f else 1f)
        g.draw(shape)

        val left = box.x + STRIPE + 8
        ActionsPanel.stateIcon(node.state).paintIcon(this, g, left, box.y + 7)
        val textLeft = left + 22
        val textRight = box.x + box.width - if (node.group && node.jobs.isNotEmpty()) ARROW_ZONE else 8
        g.font = JBFont.label().deriveFont(Font.BOLD, 12f)
        g.color = UIUtil.getLabelForeground()
        drawClipped(g, node.title, textLeft, box.y + 20, textRight)
        g.font = JBFont.label().deriveFont(11f)
        g.color = NamedColorUtil.getInactiveTextColor()
        drawClipped(g, detail(node), textLeft, box.y + 37, textRight)
        if (node.group && node.jobs.isNotEmpty()) {
            val arrow = if (box.key in expanded) AllIcons.General.ChevronUp else AllIcons.General.ChevronDown
            arrow.paintIcon(this, g, box.x + box.width - ARROW_ZONE + 4, box.y + 7)
        }
        box.legs.forEachIndexed { index, legId ->
            val leg = node.jobs.firstOrNull { it.id == legId } ?: return@forEachIndexed
            val top = box.y + JobGraphLayout.NODE_HEIGHT + index * JobGraphLayout.LEG_HEIGHT
            if (leg.id == selectedJobId) {
                g.color = UIUtil.getListSelectionBackground(false)
                g.fillRect(box.x + STRIPE, top, box.width - STRIPE - 1, JobGraphLayout.LEG_HEIGHT)
            }
            ActionsPanel.stateIcon(leg.state).paintIcon(this, g, left, top + 2)
            g.color = UIUtil.getLabelForeground()
            g.font = JBFont.label().deriveFont(11f)
            val time = duration(leg.startedAt, leg.completedAt, leg.state)
            val timeWidth = time?.let { g.fontMetrics.stringWidth(it) + 6 } ?: 0
            drawClipped(g, legName(node, leg), textLeft, top + 14, box.x + box.width - 8 - timeWidth)
            time?.let {
                g.color = NamedColorUtil.getInactiveTextColor()
                g.drawString(it, box.x + box.width - 8 - g.fontMetrics.stringWidth(it), top + 14)
            }
        }
    }

    /** "3m 2s", and for a group "2 of 3 passed"; "Skipped" for a job that didn't run. */
    internal fun detail(node: GraphNode): String {
        if (node.state == RunState.SKIPPED) return ActionsPanel.stateText(node.state)
        val parts = listOfNotNull(
            duration(node.startedAt, node.completedAt, node.state),
            if (node.group && node.jobs.isNotEmpty()) MyMessageBundle.message("actions.graph.passed", node.passed, node.jobs.size) else null,
        )
        return parts.joinToString(" · ").ifEmpty { ActionsPanel.stateText(node.state) }
    }

    private fun duration(start: Instant?, end: Instant?, state: RunState): String? {
        start ?: return null
        val until = end ?: if (!state.finished) clock() else return null
        return RunTimeline.text(Duration.between(start, until).coerceAtLeast(Duration.ZERO))
    }

    /** A leg's name without its group's: `test (ubuntu, 17)` shows `ubuntu, 17`, `Deploy / upload` shows `upload`. */
    private fun legName(node: GraphNode, leg: WorkflowJob): String {
        val name = leg.name
        val inner = name.substringAfter(" / ", "")
        if (inner.isNotEmpty() && name.startsWith(node.title)) return inner
        if (name.startsWith(node.title + " (") && name.endsWith(")")) return name.removePrefix(node.title + " (").removeSuffix(")")
        return name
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
        val graph = graph ?: return null
        val box = boxAt(event.point) ?: return null
        val node = graph.nodes[box.key] ?: return null
        val leg = box.legAt(modelPoint(event.point).y)?.let { id -> node.jobs.firstOrNull { it.id == id } }
        val esc = StringUtil::escapeXmlEntities
        val lines = mutableListOf<String>()
        if (leg != null) {
            lines += "<b>${esc(leg.name)}</b> · ${esc(ActionsPanel.stateText(leg.state))}"
            duration(leg.startedAt, leg.completedAt, leg.state)?.let { lines += MyMessageBundle.message("actions.timeline.running", it) }
        } else {
            lines += "<b>${esc(node.title)}</b> · ${esc(ActionsPanel.stateText(node.state))}"
            lines += esc(detail(node))
            val needs = node.needs.mapNotNull { graph.nodes[it]?.title }
            if (needs.isNotEmpty()) lines += MyMessageBundle.message("actions.graph.needs", needs.joinToString(", ") { esc(it) })
        }
        if (box.key in graph.criticalPath) lines += MyMessageBundle.message("actions.graph.critical")
        return "<html>" + lines.joinToString("<br>") + "</html>"
    }

    companion object {
        private const val MIN_ZOOM = 0.3
        private const val MAX_ZOOM = 2.0
        private const val ARC = 10.0
        private const val STRIPE = 4
        private const val ARROW_ZONE = 26

        private val CARD_BACKGROUND: Color = JBColor.namedColor("EditorTabs.background", JBColor(0xFFFFFF, 0x2B2D30))
        private val CARD_BORDER: Color = JBColor.namedColor("Component.borderColor", JBColor(0xC9CCD6, 0x4E5157))
        private val EDGE_COLOR = JBColor(0xA8ADBD, 0x5A5D63)
        private val CRITICAL_COLOR = JBColor(0x1F2329, 0xF0F1F2)
    }
}
