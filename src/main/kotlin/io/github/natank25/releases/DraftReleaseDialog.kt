package io.github.natank25.releases

import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.ui.DialogWrapper.IdeModalityType
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.ReleasesApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.NewRelease
import io.github.natank25.api.model.Release
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.JComponent
import javax.swing.JList

/**
 * "Draft New Release": tag (the next version after the latest release), target branch, the previous tag the notes
 * start from, title, notes ("Generate Notes" asks GitHub for the pull requests merged since then) and pre-release.
 * Creates a draft, which the Releases window can publish. Modeless, so the notes' Markdown preview works.
 */
class DraftReleaseDialog(
    private val project: Project,
    private val scope: CoroutineScope,
    private val repo: RepoCoordinates,
    private val api: ReleasesApi,
    suggestedTag: String?,
    branches: List<String>,
    defaultBranch: String?,
    tags: List<String>,
    previousTag: String?,
    private val onCreated: (Release) -> Unit,
) : DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val tagField = JBTextField(suggestedTag.orEmpty())
    private val targetBox = ComboBox((listOfNotNull(defaultBranch) + branches.filter { it != defaultBranch }).toTypedArray()).apply { isEditable = true }
    /** Null: since the latest release, GitHub's own choice. */
    private val previousBox = ComboBox((listOf<String?>(null) + tags).toTypedArray()).apply {
        renderer = object : ColoredListCellRenderer<String?>() {
            override fun customizeCellRenderer(list: JList<out String?>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value?.let(::plainForSwing) ?: MyMessageBundle.message("releases.draft.previous.auto"))
            }
        }
        selectedItem = previousTag?.takeIf { it in tags }
    }
    private val titleField = JBTextField()
    private val prereleaseBox = JBCheckBox(MyMessageBundle.message("releases.draft.prerelease"))
    private val notesEditor = MarkdownEditor(project, disposable, fileName = "release-notes.md")
    private val generateLink = ActionLink(MyMessageBundle.message("releases.draft.generate")) { generate() }

    init {
        title = MyMessageBundle.message("releases.draft.title", repo.fullName)
        setOKButtonText(MyMessageBundle.message("releases.draft.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("releases.draft.tag")) { cell(tagField).columns(20).comment(MyMessageBundle.message("releases.draft.tag.comment")) }
        row(MyMessageBundle.message("releases.draft.target")) { cell(targetBox) }
        row(MyMessageBundle.message("releases.draft.previous")) { cell(previousBox) }
        row(MyMessageBundle.message("releases.draft.name")) { cell(titleField).align(AlignX.FILL) }
        row { cell(generateLink).comment(MyMessageBundle.message("releases.draft.generate.comment")) }
        row { cell(notesEditor.component).align(Align.FILL) }.resizableRow()
        row { cell(prereleaseBox) }
    }.apply { preferredSize = JBUI.size(820, 620) }

    override fun getPreferredFocusedComponent(): JComponent = tagField

    private val tag: String get() = tagField.text.trim()
    private val target: String? @NlsSafe get() = (targetBox.editor.item ?: targetBox.selectedItem)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    override fun doValidate(): ValidationInfo? = when {
        tag.isEmpty() -> ValidationInfo(MyMessageBundle.message("releases.draft.tag.empty"), tagField)
        tag.any { it.isWhitespace() } -> ValidationInfo(MyMessageBundle.message("releases.draft.tag.spaces"), tagField)
        else -> null
    }

    /** Fills the notes (and an empty title) with GitHub's notes for the pull requests merged since the previous tag. */
    private fun generate() {
        doValidate()?.let { setErrorText(it.message, it.component); return }
        generateLink.isEnabled = false
        setErrorText(null)
        val previous = previousBox.selectedItem as String?
        scope.launch(Dispatchers.EDT) {
            try {
                val notes = withContext(Dispatchers.Default) { api.generateNotes(repo, tag, target, previous) }
                if (titleField.text.isBlank()) titleField.text = notes.name
                notesEditor.text = notes.body
            } catch (e: GitHubApiException) {
                setErrorText(e.error.toUserMessage())
            } finally {
                generateLink.isEnabled = true
            }
        }
    }

    override fun doOKAction() {
        if (!okAction.isEnabled) return
        val release = NewRelease(tag, target, titleField.text.trim(), notesEditor.text, draft = true, prerelease = prereleaseBox.isSelected)
        try {
            val created = runWithModalProgressBlocking(project, MyMessageBundle.message("releases.draft.progress")) { api.create(repo, release) }
            super.doOKAction()
            onCreated(created)
        } catch (e: GitHubApiException) {
            setErrorText(e.error.toUserMessage())
        }
    }
}
