package io.github.natank25.issues.graph

import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ClientProperty
import com.intellij.ui.JBColor
import com.intellij.ui.components.Magnificator
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.ui.GHInPlaceIcons
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Point
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.JViewport
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import kotlin.math.pow

/**
 * Draws a [GraphLayout]: issues as cards, sub-issue links as solid arrows, blocking links as dashed red arrows.
 * Click selects, double-click opens, dragging the background pans, Ctrl+wheel zooms. Put it in a scroll pane.
 */
class IssueGraphCanvas(
    /** The repository whose issues show without their repository's name. */
    private val repo: RepoCoordinates,
    private val onSelect: (IssueKey?) -> Unit,
    private val onOpen: (IssueKey) -> Unit,
    private val onPopup: (IssueKey, JComponent, Int, Int) -> Unit,
) : JComponent() {
    private var graph: IssueGraph? = null
    private var layout: GraphLayout = GraphLayout.EMPTY
    private var selected: IssueKey? = null

    var zoom: Double = 1.0
        private set

    init {
        isOpaque = true
        isFocusable = true
        // A trackpad pinch on macOS: the platform finds this through the scroll pane's viewport, shows a live preview
        // while the fingers move, then zooms here and scrolls to keep the point under the fingers in place.
        ClientProperty.put(this, Magnificator.CLIENT_PROPERTY_KEY, Magnificator { scale, at -> magnify(scale, at) })
        ToolTipManager.sharedInstance().registerComponent(this)
        val mouse = object : MouseAdapter() {
            private var dragStart: Point? = null
            private var viewStart: Point? = null

            override fun mousePressed(e: MouseEvent) {
                requestFocusInWindow()
                val key = keyAt(e.point)
                if (e.isPopupTrigger) return popup(e, key)
                if (SwingUtilities.isLeftMouseButton(e)) {
                    onSelect(key)
                    if (key == null) {
                        dragStart = e.locationOnScreen
                        viewStart = viewport()?.viewPosition
                    }
                }
            }

            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) popup(e, keyAt(e.point))
                dragStart = null
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) keyAt(e.point)?.let(onOpen)
            }

            override fun mouseDragged(e: MouseEvent) {
                val start = dragStart ?: return
                val view = viewStart ?: return
                val viewport = viewport() ?: return
                val x = (view.x - (e.locationOnScreen.x - start.x)).coerceIn(0, (width - viewport.width).coerceAtLeast(0))
                val y = (view.y - (e.locationOnScreen.y - start.y)).coerceIn(0, (height - viewport.height).coerceAtLeast(0))
                viewport.viewPosition = Point(x, y)
            }

            override fun mouseWheelMoved(e: MouseWheelEvent) {
                if (!(e.isControlDown || e.isMetaDown)) {
                    val scrollPane = SwingUtilities.getAncestorOfClass(javax.swing.JScrollPane::class.java, this@IssueGraphCanvas)
                    scrollPane?.dispatchEvent(SwingUtilities.convertMouseEvent(this@IssueGraphCanvas, e, scrollPane))
                    return
                }
                zoomAround(zoom * 1.1.pow(-e.preciseWheelRotation), e.point)
            }

            private fun popup(e: MouseEvent, key: IssueKey?) {
                key ?: return
                onSelect(key)
                onPopup(key, this@IssueGraphCanvas, e.x, e.y)
            }
        }
        addMouseListener(mouse)
        addMouseMotionListener(mouse)
        addMouseWheelListener(mouse)
    }

    fun show(graph: IssueGraph?, layout: GraphLayout, selected: IssueKey?) {
        val relaid = layout !== this.layout
        this.graph = graph
        this.layout = layout
        this.selected = selected
        if (relaid) {
            revalidate()
        }
        repaint()
    }

    fun setZoom(value: Double) = zoomAround(value, null)

    /**
     * Multiplies the zoom by [scale] without scrolling (the platform's pinch handling scrolls) and returns where
     * [at], a point of this component, is after zooming.
     */
    internal fun magnify(scale: Double, at: Point): Point {
        val before = zoom
        zoom = (zoom * scale).coerceIn(MIN_ZOOM, MAX_ZOOM)
        revalidate()
        repaint()
        val ratio = zoom / before
        return Point((at.x * ratio).toInt(), (at.y * ratio).toInt())
    }

    /** The zoom that shows the whole graph in [viewport], at most 100 %. */
    fun fitZoom(): Double {
        val viewport = viewport() ?: return 1.0
        if (layout.width == 0) return 1.0
        val scale = JBUIScale.scale(1f).toDouble()
        return minOf(viewport.width / (layout.width * scale), viewport.height / (layout.height * scale), 1.0).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    /** Scrolls so that [key] is in the middle. */
    fun reveal(key: IssueKey) {
        val box = layout.boxes[key] ?: return
        val viewport = viewport() ?: return
        val scale = scale()
        val cx = ((box.x + box.width / 2) * scale).toInt()
        val cy = ((box.y + box.height / 2) * scale).toInt()
        scrollRectToVisible(Rectangle(cx - viewport.width / 2, cy - viewport.height / 2, viewport.width, viewport.height))
    }

    private fun zoomAround(value: Double, anchor: Point?) {
        val newZoom = value.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (newZoom == zoom) return
        val viewport = viewport()
        val oldScale = scale()
        val visible = viewport?.viewPosition ?: Point()
        val at = anchor ?: Point(visible.x + (viewport?.width ?: 0) / 2, visible.y + (viewport?.height ?: 0) / 2)
        val modelX = at.x / oldScale
        val modelY = at.y / oldScale
        zoom = newZoom
        revalidate()
        if (viewport != null) {
            val scale = scale()
            val offsetX = at.x - visible.x
            val offsetY = at.y - visible.y
            viewport.validate()
            val x = (modelX * scale - offsetX).toInt().coerceIn(0, (preferredSize.width - viewport.width).coerceAtLeast(0))
            val y = (modelY * scale - offsetY).toInt().coerceIn(0, (preferredSize.height - viewport.height).coerceAtLeast(0))
            viewport.viewPosition = Point(x, y)
        }
        repaint()
    }

    private fun viewport(): JViewport? = parent as? JViewport

    private fun scale(): Double = zoom * JBUIScale.scale(1f)

    private fun keyAt(point: Point): IssueKey? {
        val scale = scale()
        return layout.nodeAt((point.x / scale).toInt(), (point.y / scale).toInt())
    }

    override fun getPreferredSize(): Dimension {
        val scale = scale()
        return Dimension((layout.width * scale).toInt(), (layout.height * scale).toInt())
    }

    override fun getToolTipText(event: MouseEvent): String? {
        val key = keyAt(event.point) ?: return null
        val graph = graph ?: return null
        val node = graph.nodes[key] ?: return null
        val lines = mutableListOf("<b>${StringUtil.escapeXmlEntities(label(key))}</b> ${StringUtil.escapeXmlEntities(node.issue.title)}")
        lines += MyMessageBundle.message(if (node.open) "issue.graph.tooltip.open" else "issue.graph.tooltip.closed")
        node.progress?.let { (done, total) -> lines += MyMessageBundle.message("issue.relations.progress", done.toString(), total.toString()) }
        graph.parent(key)?.let { lines += MyMessageBundle.message("issue.graph.tooltip.parent", StringUtil.escapeXmlEntities(label(it))) }
        graph.blockers(key).takeIf { it.isNotEmpty() }?.let { blockers ->
            lines += MyMessageBundle.message("issue.graph.tooltip.blocked.by", blockers.joinToString(", ") { StringUtil.escapeXmlEntities(label(it)) })
        }
        graph.blocked(key).takeIf { it.isNotEmpty() }?.let { blocked ->
            lines += MyMessageBundle.message("issue.graph.tooltip.blocking", blocked.joinToString(", ") { StringUtil.escapeXmlEntities(label(it)) })
        }
        return "<html>" + lines.joinToString("<br>") + "</html>"
    }

    private fun label(key: IssueKey) = if (key.repo == repo) "#${key.number}" else "${key.repo.fullName}#${key.number}"

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.color = UIUtil.getPanelBackground()
            g2.fillRect(0, 0, width, height)
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            g2.scale(scale(), scale())
            val graph = graph ?: return
            val selected = selected
            val near = selected?.let { s -> layout.edges.filter { it.edge.from == s || it.edge.to == s }.toSet() }.orEmpty()
            layout.edges.filter { it !in near }.forEach { paintEdge(g2, it, dimmed = selected != null) }
            near.forEach { paintEdge(g2, it, dimmed = false, bold = true) }
            val neighbours = near.flatMap { listOf(it.edge.from, it.edge.to) }.toSet()
            for ((key, box) in layout.boxes) {
                val node = graph.nodes[key] ?: continue
                paintNode(g2, graph, node, box, selected = key == selected, dimmed = selected != null && key != selected && key !in neighbours)
            }
        } finally {
            g2.dispose()
        }
    }

    private fun paintEdge(g: Graphics2D, routed: RoutedEdge, dimmed: Boolean, bold: Boolean = false) {
        val points = routed.points
        if (points.size < 2) return
        val blocks = routed.edge.kind == EdgeKind.BLOCKS
        val path = Path2D.Double()
        path.moveTo(points[0].x.toDouble(), points[0].y.toDouble())
        if (routed.route == Route.CURVE && points.size == 4) {
            path.curveTo(points[1].x.toDouble(), points[1].y.toDouble(), points[2].x.toDouble(), points[2].y.toDouble(),
                points[3].x.toDouble(), points[3].y.toDouble())
        } else {
            // Straight runs with rounded corners.
            for (i in 1 until points.size) {
                val b = points[i]
                if (i == points.lastIndex) {
                    path.lineTo(b.x.toDouble(), b.y.toDouble())
                    break
                }
                val a = points[i - 1]
                val c = points[i + 1]
                val r = minOf(CORNER, distance(a, b) / 2, distance(b, c) / 2)
                val before = toward(b, a, r)
                val after = toward(b, c, r)
                path.lineTo(before.first, before.second)
                path.quadTo(b.x.toDouble(), b.y.toDouble(), after.first, after.second)
            }
        }
        val old = g.composite
        // Curves cross the chart, so they stay lighter unless they belong to the selected issue.
        val alpha = when {
            dimmed -> 0.3f
            routed.route == Route.CURVE && !bold -> 0.75f
            else -> 1f
        }
        if (alpha < 1f) g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha)
        g.color = if (blocks) BLOCK_COLOR else PARENT_COLOR
        val width = if (bold) 2.4f else 1.4f
        g.stroke = if (blocks) BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, floatArrayOf(6f, 4f), 0f)
        else BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(path)
        val tip = points.last()
        val from = points[points.size - 2]
        val length = distance(from, tip).takeIf { it > 0 } ?: 1.0
        val ux = (tip.x - from.x) / length
        val uy = (tip.y - from.y) / length
        val baseX = tip.x - ux * ARROW * 1.6
        val baseY = tip.y - uy * ARROW * 1.6
        val arrow = Path2D.Double().apply {
            moveTo(tip.x.toDouble(), tip.y.toDouble())
            lineTo(baseX - uy * ARROW, baseY + ux * ARROW)
            lineTo(baseX + uy * ARROW, baseY - ux * ARROW)
            closePath()
        }
        g.stroke = BasicStroke(1f)
        g.fill(arrow)
        g.composite = old
    }

    private fun distance(a: LPoint, b: LPoint) = Math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble())

    /** The point [r] away from [from] toward [to]. */
    private fun toward(from: LPoint, to: LPoint, r: Double): Pair<Double, Double> {
        val d = distance(from, to).takeIf { it > 0 } ?: return from.x.toDouble() to from.y.toDouble()
        return from.x + (to.x - from.x) * r / d to from.y + (to.y - from.y) * r / d
    }

    private fun paintNode(g: Graphics2D, graph: IssueGraph, node: GraphNode, box: LBox, selected: Boolean, dimmed: Boolean) {
        val old = g.composite
        if (dimmed) g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.55f)
        val shape = RoundRectangle2D.Double(box.x.toDouble(), box.y.toDouble(), box.width.toDouble(), box.height.toDouble(), ARC, ARC)
        g.color = CARD_BACKGROUND
        g.fill(shape)
        val stateColor = stateColor(node.issue.state, node.issue.stateReason)
        val clip = g.clip
        g.clip(shape)
        g.color = stateColor
        g.fillRect(box.x, box.y, STRIPE, box.height)
        g.clip = clip
        g.color = if (selected) JBUI.CurrentTheme.Focus.focusColor() else CARD_BORDER
        g.stroke = BasicStroke(if (selected) 2.2f else 1f)
        g.draw(shape)

        val textColor = if (node.open) UIUtil.getLabelForeground() else NamedColorUtil.getInactiveTextColor()
        val left = box.x + STRIPE + 8
        val right = box.x + box.width - 8
        unscaled(GHInPlaceIcons.forIssue(node.issue.state, node.issue.stateReason)).paintIcon(this, g, left, box.y + 7)
        g.font = boldFont
        val fm = g.fontMetrics
        val number = label(node.key)
        g.color = textColor
        val numberX = left + 20
        g.drawString(number, numberX, box.y + 19)
        var trailingX = right
        node.progress?.let { (done, total) ->
            g.font = smallFont
            val text = "$done/$total"
            val w = g.fontMetrics.stringWidth(text)
            trailingX -= w
            g.color = if (done == total) OPEN_COLOR else NamedColorUtil.getInactiveTextColor()
            g.drawString(text, trailingX, box.y + 19)
            trailingX -= 8
        }
        if (node.open && graph.openBlockers(node.key).isNotEmpty()) {
            g.font = smallFont
            val text = MyMessageBundle.message("issue.graph.blocked")
            val w = g.fontMetrics.stringWidth(text)
            val x = (trailingX - w).coerceAtLeast(numberX + fm.stringWidth(number) + 8)
            g.color = BLOCK_COLOR
            g.drawString(text, x, box.y + 19)
        }
        g.font = plainFont
        g.color = textColor
        g.drawString(truncate(node.issue.title, g.fontMetrics, right - left), left, box.y + 38)
        g.composite = old
    }

    private fun truncate(text: String, fm: FontMetrics, width: Int): String {
        if (fm.stringWidth(text) <= width) return text
        var end = text.length
        while (end > 0 && fm.stringWidth(text.substring(0, end) + "…") > width) end--
        return text.substring(0, end).trimEnd() + "…"
    }

    /** Fonts in layout units: the component scales the whole drawing. */
    private val plainFont: Font get() = unscaled(JBFont.label())
    private val boldFont: Font get() = unscaled(JBFont.label().asBold())
    private val smallFont: Font get() = unscaled(JBFont.small())

    private fun unscaled(font: Font): Font = font.deriveFont(font.size2D / JBUIScale.scale(1f))

    private fun unscaled(icon: javax.swing.Icon): javax.swing.Icon =
        JBUIScale.scale(1f).let { if (it == 1f) icon else com.intellij.util.IconUtil.scale(icon, this, 1f / it) }

    companion object {
        const val MIN_ZOOM = 0.15
        const val MAX_ZOOM = 2.5
        private const val ARC = 10.0
        private const val STRIPE = 4
        private const val ARROW = 4.5
        private const val CORNER = 8.0

        val PARENT_COLOR: Color = JBColor(0x8C8F99, 0x7E828C)
        val BLOCK_COLOR: Color = JBColor(0xD1242F, 0xF85149)
        private val OPEN_COLOR: Color = JBColor(0x1A7F37, 0x3FB950)
        private val CLOSED_COLOR: Color = JBColor(0x8250DF, 0xA371F7)
        private val NOT_PLANNED_COLOR: Color = JBColor(0x6E7781, 0x8B949E)
        private val CARD_BACKGROUND: Color = JBColor.namedColor("EditorTabs.background", JBColor(0xFFFFFF, 0x2B2D30))
        private val CARD_BORDER: Color = JBColor.namedColor("Component.borderColor", JBColor(0xC9CCD6, 0x4E5157))

        fun stateColor(state: IssueState, reason: IssueStateReason?): Color = when {
            state == IssueState.OPEN -> OPEN_COLOR
            reason == IssueStateReason.NOT_PLANNED || reason == IssueStateReason.DUPLICATE -> NOT_PLANNED_COLOR
            else -> CLOSED_COLOR
        }
    }
}
