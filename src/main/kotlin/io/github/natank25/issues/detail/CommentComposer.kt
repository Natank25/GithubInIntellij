package io.github.natank25.issues.detail

import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.ui.MarkdownEditor
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JComponent
import javax.swing.KeyStroke

/**
 * Comment box (the IDE's Markdown editor) with a Comment button; Ctrl+Enter (Cmd+Enter on macOS) also submits.
 * [extraButtons] sit left of it, e.g. a pull request's Approve and Request changes.
 */
internal class CommentComposer(
    project: Project,
    parent: Disposable,
    extraButtons: List<Button> = emptyList(),
    private val onSubmit: (String) -> Unit,
) : BorderLayoutPanel() {
    /** [needsText]: disabled while the box is empty. */
    class Button(val text: String, val needsText: Boolean, val onClick: (String) -> Unit)

    private val editor = MarkdownEditor(project, parent).apply {
        placeholder = MyMessageBundle.message("issue.detail.comment.placeholder")
    }
    private val extras = extraButtons.map { b -> b to JButton(b.text).apply { addActionListener { b.onClick(editor.text) } } }
    private val submit = JButton(MyMessageBundle.message("issue.detail.comment.submit")).apply { isEnabled = false }
    private val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground() }
    private var busy = false

    val preferredFocus: JComponent get() = editor.preferredFocusedComponent ?: editor.component

    init {
        border = JBUI.Borders.compound(JBUI.Borders.customLineTop(JBColor.border()), JBUI.Borders.empty(6, 12, 8, 12))
        addToCenter(editor.component.apply { preferredSize = JBUI.size(400, 140) })
        addToBottom(BorderLayoutPanel().apply {
            border = JBUI.Borders.emptyTop(6)
            addToCenter(error)
            addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                extras.forEach { add(it.second) }
                add(submit)
            })
        })

        editor.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) = updateButton()
        })
        submit.addActionListener { submitIfReady() }
        // Cmd on macOS, Ctrl elsewhere; not Toolkit's menu mask, which throws without a display (CI's tests)
        val menuMask = if (SystemInfo.isMac) InputEvent.META_DOWN_MASK else InputEvent.CTRL_DOWN_MASK
        val keyStroke = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuMask)
        editor.onKeyStroke(keyStroke, ::submitIfReady)
        submit.toolTipText = KeymapUtil.getKeystrokeText(keyStroke)
    }

    val text: String get() = editor.text

    fun setBusy(value: Boolean) {
        busy = value
        editor.isEditable = !value
        updateButton()
    }

    fun showError(message: String?) {
        error.text = message.orEmpty()
    }

    fun clear() {
        editor.text = ""
        showError(null)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        editor.isEditable = enabled && !busy
        updateButton()
    }

    private fun submitIfReady() {
        if (submit.isEnabled) onSubmit(editor.text)
    }

    private fun updateButton() {
        val ready = isEnabled && !busy
        submit.isEnabled = ready && editor.text.isNotBlank()
        extras.forEach { (b, button) -> button.isEnabled = ready && (!b.needsText || editor.text.isNotBlank()) }
    }
}
