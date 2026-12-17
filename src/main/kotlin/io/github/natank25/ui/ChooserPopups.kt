package io.github.natank25.ui

import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.ui.CheckBoxList
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ListSpeedSearch
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JList

object ChooserPopups {
    /**
     * A popup with one checkbox per item, under [owner] (or at [at]). [onDone] gets the checked items when the popup
     * closes, and is not called when nothing changed.
     */
    fun <T : Any> multiSelect(
        owner: JComponent,
        title: String,
        items: List<T>,
        selected: Set<T>,
        text: (T) -> String,
        at: RelativePoint? = null,
        onDone: (Set<T>) -> Unit,
    ) {
        val list = CheckBoxList<T>()
        items.forEach { list.addItem(it, text(it), it in selected) }
        ListSpeedSearch.installOn(list) { checkBox -> checkBox.text }
        JBPopupFactory.getInstance()
            .createComponentPopupBuilder(JBScrollPane(list).apply { preferredSize = JBUI.size(260, 280) }, list)
            .setTitle(title)
            .setRequestFocus(true)
            .setResizable(true)
            .setMovable(true)
            .setCancelOnClickOutside(true)
            .addListener(object : JBPopupListener {
                override fun onClosed(event: LightweightWindowEvent) {
                    val chosen = items.filter { list.isItemSelected(it) }.toSet()
                    if (chosen != selected) onDone(chosen)
                }
            })
            .createPopup()
            .let { if (at != null) it.show(at) else it.showUnderneathOf(owner) }
    }

    /** A list popup under [owner] (or at [at]); [onChosen] gets the picked item. */
    fun <T : Any> singleSelect(
        owner: JComponent,
        title: String,
        items: List<T>,
        text: (T) -> String,
        icon: (T) -> Icon? = { null },
        at: RelativePoint? = null,
        onChosen: (T) -> Unit,
    ) {
        JBPopupFactory.getInstance()
            .createPopupChooserBuilder(items)
            .setTitle(title)
            .setRenderer(object : ColoredListCellRenderer<T>() {
                override fun customizeCellRenderer(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    if (value == null) return
                    this.icon = icon(value)
                    append(text(value))
                }
            })
            .setNamerForFiltering(text)
            .setItemChosenCallback(onChosen)
            .createPopup()
            .let { if (at != null) it.show(at) else it.showUnderneathOf(owner) }
    }
}
