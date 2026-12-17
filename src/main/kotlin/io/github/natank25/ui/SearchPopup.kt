package io.github.natank25.ui

import com.intellij.openapi.application.EDT
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

/**
 * A search field over a list that [search] fills as the user types (after a short pause; at once for the empty
 * text). Enter or a double-click picks the selected item; Up and Down move in the list without leaving the field.
 * Shown under [owner], or in its middle with [centered] (when the owner is a whole panel).
 */
object SearchPopup {
    /** How a found item looks: [prefix] in grey (such as "#12"), then [text]. */
    data class Presentation(val text: String, val prefix: String = "", val icon: Icon? = null)

    fun <T : Any> show(
        owner: JComponent,
        scope: CoroutineScope,
        title: String,
        placeholder: String,
        nothingFound: String,
        search: suspend (String) -> List<T>,
        present: (T) -> Presentation,
        centered: Boolean = false,
        onChosen: (T) -> Unit,
    ) {
        val model = CollectionListModel<T>()
        val list = JBList(model).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = object : ColoredListCellRenderer<T>() {
                override fun customizeCellRenderer(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    value ?: return
                    val shown = present(value)
                    icon = shown.icon
                    if (shown.prefix.isNotEmpty()) append("${shown.prefix}  ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    append(plainForSwing(shown.text))
                }
            }
        }
        val field = SearchTextField(false).apply { textEditor.emptyText.text = placeholder }
        lateinit var popup: JBPopup
        fun choose() {
            val chosen = list.selectedValue ?: return
            popup.closeOk(null)
            onChosen(chosen)
        }

        var job: Job? = null
        fun load(text: String, wait: Boolean) {
            job?.cancel()
            list.setPaintBusy(true)
            job = scope.launch(Dispatchers.EDT) {
                if (wait) delay(DELAY_MS)
                try {
                    val found = search(text)
                    model.replaceAll(found)
                    list.emptyText.text = nothingFound
                    if (found.isNotEmpty()) list.selectedIndex = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GitHubApiException) {
                    model.removeAll()
                    list.emptyText.text = e.error.toUserMessage()
                } finally {
                    list.setPaintBusy(false)
                }
            }
        }

        field.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = load(field.text, wait = true)
        })
        field.textEditor.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_ENTER -> {
                        choose()
                        e.consume()
                    }
                    KeyEvent.VK_UP, KeyEvent.VK_DOWN -> {
                        val step = if (e.keyCode == KeyEvent.VK_UP) -1 else 1
                        if (model.size > 0) {
                            list.selectedIndex = (list.selectedIndex + step).coerceIn(0, model.size - 1)
                            list.ensureIndexIsVisible(list.selectedIndex)
                        }
                        e.consume()
                    }
                }
            }
        })
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2) choose()
            }
        })
        list.emptyText.text = MyMessageBundle.message("search.popup.loading")
        val content = BorderLayoutPanel().apply {
            addToTop(field)
            addToCenter(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
            preferredSize = JBUI.size(420, 320)
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(content, field.textEditor)
            .setTitle(title)
            .setRequestFocus(true)
            .setResizable(true)
            .setMovable(true)
            .setCancelOnClickOutside(true)
            .setCancelCallback { job?.cancel(); true }
            .createPopup()
        load("", wait = false)
        if (centered) popup.showInCenterOf(owner) else popup.showUnderneathOf(owner)
    }

    private const val DELAY_MS = 300L
}
