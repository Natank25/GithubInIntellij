package io.github.natank25.issues.detail

import com.intellij.icons.AllIcons
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.keymap.KeymapUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.ui.InplaceButton
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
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
 * [extraButtons] sit left of it, e.g. a pull request's Approve and Request changes. With [collapseKey] the box can
 * be hidden to a one-line bar (its text kept), remembered under that key and shared by the boxes using it.
 */
internal class CommentComposer(
    project: Project,
    parent: Disposable,
    extraButtons: List<Button> = emptyList(),
    private val collapseKey: String? = null,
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

    /** The box, when it isn't collapsed. */
    private val box = BorderLayoutPanel()

    /** What is left when collapsed: a link that brings the box back. */
    private val showLink = ActionLink(MyMessageBundle.message("issue.detail.comment.show")) { expand() }
    private val bar = BorderLayoutPanel().apply {
        border = JBUI.Borders.empty(4, 12)
        addToCenter(showLink)
        addToRight(InplaceButton(MyMessageBundle.message("issue.detail.comment.show.box"), AllIcons.General.ChevronUp) { expand() })
    }

    /** Hidden to the bar; only with a [collapseKey]. */
    var collapsed: Boolean = false
        private set

    val preferredFocus: JComponent get() = if (collapsed) showLink else editor.preferredFocusedComponent ?: editor.component

    init {
        border = JBUI.Borders.customLineTop(JBColor.border())
        box.border = JBUI.Borders.empty(6, 12, 8, 12)
        box.addToCenter(editor.component.apply { preferredSize = JBUI.size(400, 140) })
        box.addToBottom(BorderLayoutPanel().apply {
            border = JBUI.Borders.emptyTop(6)
            if (collapseKey != null) {
                addToLeft(InplaceButton(MyMessageBundle.message("issue.detail.comment.hide"), AllIcons.General.ChevronDown) { setCollapsed(true) }
                    .apply { border = JBUI.Borders.emptyRight(6) })
            }
            addToCenter(error)
            addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                extras.forEach { add(it.second) }
                add(submit)
            })
        })

        addToCenter(box)
        syncCollapsed()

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

    var text: String
        get() = editor.text
        set(value) {
            editor.text = value
        }

    /** Hides the box to its bar, or shows it, and remembers the choice. */
    fun setCollapsed(value: Boolean) {
        val key = collapseKey ?: return
        PropertiesComponent.getInstance().setValue(key, value, false)
        showCollapsed(value)
    }

    /** Takes the remembered choice, which another box with the same key may have changed. */
    fun syncCollapsed() {
        showCollapsed(collapseKey != null && PropertiesComponent.getInstance().getBoolean(collapseKey, false))
    }

    override fun addNotify() {
        super.addNotify()
        syncCollapsed()
    }

    private fun showCollapsed(value: Boolean) {
        if (value) updateShowLink()
        if (value == collapsed && componentCount > 0) return
        collapsed = value
        removeAll()
        addToCenter(if (value) bar else box)
        revalidate()
        repaint()
    }

    private fun updateShowLink() {
        showLink.text = MyMessageBundle.message(if (editor.text.isBlank()) "issue.detail.comment.show" else "issue.detail.comment.show.draft")
    }

    private fun expand() {
        setCollapsed(false)
        preferredFocus.requestFocusInWindow()
    }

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
