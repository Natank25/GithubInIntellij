package io.github.natank25.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.project.DumbAware
import com.intellij.util.ui.components.BorderLayoutPanel
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.fileEditor.ex.FileEditorProviderManager
import com.intellij.openapi.fileEditor.impl.text.TextEditorProvider
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.LightVirtualFile
import javax.swing.JComponent
import javax.swing.KeyStroke

/**
 * The IDE's own Markdown editor on an in-memory file: text, rendered preview, or both side by side. In an editor
 * tab the IDE puts the buttons for that in the tab header, which an embedded editor lacks, so this adds its own
 * Editor / Split / Preview buttons and remembers the choice for every markdown box; until the first choice the
 * layout is the user's default from Settings > Languages & Frameworks > Markdown.
 * Falls back to a plain Markdown text editor when the Markdown plugin's split editor is not available.
 *
 * Disposed with [parent], or earlier with [Disposer.dispose].
 */
class MarkdownEditor(
    private val project: Project,
    parent: Disposable,
    initialText: String = "",
    fileName: String = "comment.md",
) : Disposable {
    private val file = LightVirtualFile(fileName, FileTypeManager.getInstance().getFileTypeByExtension("md"), normalize(initialText))

    val document: Document = FileDocumentManager.getInstance().getDocument(file) ?: error("no document for $fileName")

    private val fileEditor: FileEditor = createFileEditor().also {
        Disposer.register(this, it)
        it.selectNotify()
    }

    /** The text part; [TextEditorWithPreview] is a [TextEditor] too. */
    private val editor: EditorEx? = ((fileEditor as? TextEditor)?.editor as? EditorEx)?.apply {
        settings.apply {
            isLineNumbersShown = false
            isFoldingOutlineShown = false
            additionalLinesCount = 0
            isUseSoftWraps = true
        }
        setShowPlaceholderWhenFocused(true)
    }

    private val splitEditor: TextEditorWithPreview? = (fileEditor as? TextEditorWithPreview)?.apply {
        savedLayout()?.let(::setLayout)
    }

    /** The editor with the layout buttons. The IDE's own editor actions find it through [PlatformDataKeys.FILE_EDITOR]. */
    val component: JComponent = UiDataProvider.wrapComponent(BorderLayoutPanel().apply {
        splitEditor?.let { addToTop(layoutToolbar(it, fileEditor.component)) }
        addToCenter(fileEditor.component)
    }) { sink ->
        sink[PlatformDataKeys.FILE_EDITOR] = fileEditor
    }

    val preferredFocusedComponent: JComponent? get() = fileEditor.preferredFocusedComponent

    /** True when this is the Markdown plugin's editor with preview, not the plain-text fallback. */
    internal val hasPreview: Boolean get() = splitEditor != null

    /** Text, preview or both; null for the plain-text fallback. Setting it remembers the choice. */
    internal var layout: TextEditorWithPreview.Layout?
        get() = splitEditor?.getLayout()
        set(value) {
            val editor = splitEditor ?: return
            if (value == null) return
            editor.setLayout(value)
            PropertiesComponent.getInstance().setValue(LAYOUT_KEY, value.id)
        }

    init {
        Disposer.register(parent, this)
    }

    var text: String
        get() = document.text
        set(value) {
            val normalized = normalize(value)
            if (normalized != document.text) WriteCommandAction.runWriteCommandAction(project) { document.setText(normalized) }
        }

    var placeholder: String? = null
        set(value) {
            field = value
            editor?.setPlaceholder(value)
        }

    var isEditable: Boolean
        get() = editor?.isViewer != true
        set(value) {
            editor?.isViewer = !value
        }

    fun addDocumentListener(listener: DocumentListener) = document.addDocumentListener(listener, this)

    /** Runs [action] on [keyStroke] while the text has focus, ahead of the keymap (Ctrl+Enter is Split Line there). */
    fun onKeyStroke(keyStroke: KeyStroke, action: () -> Unit) {
        val target = editor?.contentComponent ?: return
        DumbAwareAction.create { action() }.registerCustomShortcutSet(CustomShortcutSet(keyStroke), target, this)
    }

    override fun dispose() = Unit

    private fun createFileEditor(): FileEditor {
        val split = FileEditorProviderManager.getInstance().getProvider(SPLIT_EDITOR_ID)?.takeIf { it.accept(project, file) }
        return split?.createEditor(project, file) ?: TextEditorProvider.getInstance().createEditor(project, file)
    }

    private fun layoutToolbar(editor: TextEditorWithPreview, target: JComponent): JComponent {
        val actions = LAYOUTS.map { choice ->
            object : ToggleAction(choice.getName(), null, choice.getIcon(editor)), DumbAware {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun isSelected(e: AnActionEvent) = layout == choice
                override fun setSelected(e: AnActionEvent, state: Boolean) {
                    if (state) layout = choice
                }
            }
        }
        val toolbar = ActionManager.getInstance().createActionToolbar(TOOLBAR_PLACE, DefaultActionGroup(actions), true).apply {
            targetComponent = target
            isReservePlaceAutoPopupIcon = false
        }
        return BorderLayoutPanel().apply { addToRight(toolbar.component) }
    }

    private companion object {
        const val TOOLBAR_PLACE = "GHInPlace.MarkdownEditor"
        const val LAYOUT_KEY = "GHInPlace.markdownEditor.layout"

        /** Button order, as in the IDE's own editor tabs. */
        val LAYOUTS = listOf(
            TextEditorWithPreview.Layout.SHOW_EDITOR,
            TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW,
            TextEditorWithPreview.Layout.SHOW_PREVIEW,
        )

        fun savedLayout(): TextEditorWithPreview.Layout? =
            PropertiesComponent.getInstance().getValue(LAYOUT_KEY)?.let { id -> LAYOUTS.find { it.id == id } }

        /** The Markdown plugin's editor-with-preview provider; looked up by ID because its class is internal. */
        const val SPLIT_EDITOR_ID = "markdown-preview-editor"

        fun normalize(text: String) = StringUtil.convertLineSeparators(text)
    }
}
