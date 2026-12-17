package io.github.natank25.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.ListSelectionModel

class RightClickSelectionTest {
    private val list = JList(arrayOf("one", "two", "three")).apply {
        setSize(200, 200)
        RightClickSelection.install(this)
    }

    private fun press(index: Int, button: Int = MouseEvent.BUTTON3) {
        val cell = list.getCellBounds(index, index)
        val mask = if (button == MouseEvent.BUTTON3) InputEvent.BUTTON3_DOWN_MASK else InputEvent.BUTTON1_DOWN_MASK
        list.dispatchEvent(MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0L, mask, cell.x + 5, cell.y + 2, 1, button == MouseEvent.BUTTON3, button))
    }

    @Test
    fun `a right-click selects the row under the mouse`() {
        list.selectedIndex = 0
        press(2)
        assertEquals(listOf(2), list.selectedIndices.toList())
    }

    @Test
    fun `a row already in a multiple selection keeps it`() {
        list.selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        list.setSelectedIndices(intArrayOf(0, 1))
        press(1)
        assertEquals(listOf(0, 1), list.selectedIndices.toList())
    }

    @Test
    fun `below the last row nothing changes`() {
        list.selectedIndex = 0
        val last = list.getCellBounds(2, 2)
        list.dispatchEvent(MouseEvent(list, MouseEvent.MOUSE_PRESSED, 0L, InputEvent.BUTTON3_DOWN_MASK, 5, last.y + last.height + 20, 1, true, MouseEvent.BUTTON3))
        assertEquals(listOf(0), list.selectedIndices.toList())
    }
}
