package io.github.natank25.ui

import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle

/** "Write / Preview" tabs: a plain text area for markdown and its rendering. */
class MarkdownEditor(private val preview: MarkdownPane, rows: Int = 4) : JBTabbedPane() {
    val textArea = JBTextArea(rows, 40).apply {
        lineWrap = true
        wrapStyleWord = true
    }

    var text: String
        get() = textArea.text
        set(value) {
            textArea.text = value
            textArea.caretPosition = 0
        }

    init {
        addTab(MyMessageBundle.message("issue.detail.comment.write"), JBScrollPane(textArea))
        addTab(MyMessageBundle.message("issue.detail.comment.preview"), JBScrollPane(preview).apply { border = JBUI.Borders.empty(4) })
        addChangeListener { if (selectedIndex == 1) preview.setMarkdown(textArea.text) }
    }
}
