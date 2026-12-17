package io.github.natank25.ui

import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.JTree
import javax.swing.SwingUtilities

/**
 * A right-click selects the row under the mouse first, so the context menu acts on that row, not on the one
 * selected before (a row already in a multiple selection keeps it). Install before the popup menu, so this runs
 * first.
 */
object RightClickSelection {
    fun install(list: JList<*>) = list.addMouseListener(object : MouseAdapter() {
        override fun mousePressed(e: MouseEvent) {
            if (!SwingUtilities.isRightMouseButton(e)) return
            val index = list.locationToIndex(e.point)
            if (index < 0 || list.getCellBounds(index, index)?.contains(e.point) != true) return
            if (!list.isSelectedIndex(index)) list.selectedIndex = index
        }
    })

    fun install(tree: JTree) = tree.addMouseListener(object : MouseAdapter() {
        override fun mousePressed(e: MouseEvent) {
            if (!SwingUtilities.isRightMouseButton(e)) return
            val path = tree.getPathForLocation(e.x, e.y) ?: return
            if (!tree.isPathSelected(path)) tree.selectionPath = path
        }
    })
}
