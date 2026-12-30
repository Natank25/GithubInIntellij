package io.github.natank25.ui

import com.intellij.ui.scale.JBUIScale
import java.awt.Dimension
import java.awt.Point
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.JComponent
import javax.swing.JScrollPane
import javax.swing.JViewport
import javax.swing.SwingUtilities
import kotlin.math.pow

/**
 * Zoom and pan for a painted [component] in a scroll pane: dragging where [canPan] allows moves the view, Ctrl+wheel
 * (Cmd+wheel) zooms around the pointer, the plain wheel scrolls. [contentSize] is the drawing's size at 100 %, in
 * unscaled pixels; the component paints with [scale] and returns [preferredSize].
 */
class ZoomPan(
    private val component: JComponent,
    private val contentSize: () -> Dimension,
    private val canPan: (Point) -> Boolean,
    private val minZoom: Double,
    private val maxZoom: Double,
) {
    var zoom: Double = 1.0
        private set

    init {
        val mouse = object : MouseAdapter() {
            private var dragStart: Point? = null
            private var viewStart: Point? = null

            override fun mousePressed(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e) && !e.isPopupTrigger && canPan(e.point)) {
                    dragStart = e.locationOnScreen
                    viewStart = viewport()?.viewPosition
                }
            }

            override fun mouseReleased(e: MouseEvent) {
                dragStart = null
            }

            override fun mouseDragged(e: MouseEvent) {
                val start = dragStart ?: return
                val view = viewStart ?: return
                val viewport = viewport() ?: return
                val x = (view.x - (e.locationOnScreen.x - start.x)).coerceIn(0, (component.width - viewport.width).coerceAtLeast(0))
                val y = (view.y - (e.locationOnScreen.y - start.y)).coerceIn(0, (component.height - viewport.height).coerceAtLeast(0))
                viewport.viewPosition = Point(x, y)
            }

            override fun mouseWheelMoved(e: MouseWheelEvent) {
                if (!(e.isControlDown || e.isMetaDown)) {
                    val scrollPane = SwingUtilities.getAncestorOfClass(JScrollPane::class.java, component)
                    scrollPane?.dispatchEvent(SwingUtilities.convertMouseEvent(component, e, scrollPane))
                    return
                }
                zoomAround(zoom * 1.1.pow(-e.preciseWheelRotation), e.point)
            }
        }
        component.addMouseListener(mouse)
        component.addMouseMotionListener(mouse)
        component.addMouseWheelListener(mouse)
    }

    /** Pixels per unscaled pixel of the drawing. */
    fun scale(): Double = zoom * JBUIScale.scale(1f)

    fun preferredSize(): Dimension {
        val size = contentSize()
        val scale = scale()
        return Dimension((size.width * scale).toInt(), (size.height * scale).toInt())
    }

    fun setZoom(value: Double) = zoomAround(value, null)

    /** The zoom that shows the whole drawing in the viewport, at most 100 %. */
    fun fitZoom(): Double {
        val viewport = viewport() ?: return 1.0
        val size = contentSize()
        if (size.width == 0 || size.height == 0) return 1.0
        val scale = JBUIScale.scale(1f).toDouble()
        return minOf(viewport.width / (size.width * scale), viewport.height / (size.height * scale), 1.0).coerceIn(minZoom, maxZoom)
    }

    /** Keeps the drawing's point under [anchor] (the middle of the view when null) where it is. */
    private fun zoomAround(value: Double, anchor: Point?) {
        val newZoom = value.coerceIn(minZoom, maxZoom)
        if (newZoom == zoom) return
        val viewport = viewport()
        val oldScale = scale()
        val visible = viewport?.viewPosition ?: Point()
        val at = anchor ?: Point(visible.x + (viewport?.width ?: 0) / 2, visible.y + (viewport?.height ?: 0) / 2)
        val modelX = at.x / oldScale
        val modelY = at.y / oldScale
        zoom = newZoom
        component.revalidate()
        if (viewport != null) {
            val scale = scale()
            val offsetX = at.x - visible.x
            val offsetY = at.y - visible.y
            viewport.validate()
            val preferred = component.preferredSize
            val x = (modelX * scale - offsetX).toInt().coerceIn(0, (preferred.width - viewport.width).coerceAtLeast(0))
            val y = (modelY * scale - offsetY).toInt().coerceIn(0, (preferred.height - viewport.height).coerceAtLeast(0))
            viewport.viewPosition = Point(x, y)
        }
        component.repaint()
    }

    fun viewport(): JViewport? = component.parent as? JViewport
}
