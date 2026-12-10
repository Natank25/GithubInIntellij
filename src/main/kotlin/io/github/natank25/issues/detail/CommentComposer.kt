package io.github.natank25.issues.detail

import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.DocumentAdapter
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.ui.MarkdownPane
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.JButton
import javax.swing.KeyStroke
import javax.swing.event.DocumentEvent

/** "Write / Preview" comment box with a Comment button; Ctrl+Enter (Cmd+Enter on macOS) also submits. */
internal class CommentComposer(preview: MarkdownPane, private val onSubmit: (String) -> Unit) : BorderLayoutPanel() {
    val textArea = JBTextArea(4, 40).apply {
        lineWrap = true
        wrapStyleWord = true
        emptyText.text = MyMessageBundle.message("issue.detail.comment.placeholder")
    }
    private val submit = JButton(MyMessageBundle.message("issue.detail.comment.submit")).apply { isEnabled = false }
    private val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground() }
    private var busy = false

    init {
        border = JBUI.Borders.compound(JBUI.Borders.customLineTop(com.intellij.ui.JBColor.border()), JBUI.Borders.empty(6, 12, 8, 12))
        val tabs = JBTabbedPane().apply {
            addTab(MyMessageBundle.message("issue.detail.comment.write"), JBScrollPane(textArea))
            addTab(MyMessageBundle.message("issue.detail.comment.preview"), JBScrollPane(preview).apply { border = JBUI.Borders.empty(4) })
            addChangeListener { if (selectedIndex == 1) preview.setMarkdown(textArea.text) }
        }
        addToCenter(tabs)
        addToBottom(BorderLayoutPanel().apply {
            border = JBUI.Borders.emptyTop(6)
            addToCenter(error)
            addToRight(submit)
        })

        textArea.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = updateButton()
        })
        submit.addActionListener { submitIfReady() }
        val keyStroke = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx)
        textArea.inputMap.put(keyStroke, "ghinplace.submitComment")
        textArea.actionMap.put("ghinplace.submitComment", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = submitIfReady()
        })
        submit.toolTipText = KeymapTextHelper.text(keyStroke)
    }

    fun setBusy(value: Boolean) {
        busy = value
        textArea.isEditable = !value
        updateButton()
    }

    fun showError(message: String?) {
        error.text = message.orEmpty()
    }

    fun clear() {
        textArea.text = ""
        showError(null)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        textArea.isEnabled = enabled
        updateButton()
    }

    private fun submitIfReady() {
        if (submit.isEnabled) onSubmit(textArea.text)
    }

    private fun updateButton() {
        submit.isEnabled = isEnabled && !busy && textArea.text.isNotBlank()
    }
}

private object KeymapTextHelper {
    fun text(keyStroke: KeyStroke): String = com.intellij.openapi.keymap.KeymapUtil.getKeystrokeText(keyStroke)
}
