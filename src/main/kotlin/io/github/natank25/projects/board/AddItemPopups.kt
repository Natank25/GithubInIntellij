package io.github.natank25.projects.board

import io.github.natank25.ui.SearchPopup
import kotlinx.coroutines.coroutineScope
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.DialogWrapper.IdeModalityType
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.projects.board.ItemSearch.Candidate
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent

/** The project tab's "+ Add Item": a draft, or an issue or pull request of the tab's repository. */
internal object AddItemPopups {
    private enum class Kind(val key: String) { DRAFT("board.add.draft"), EXISTING("board.add.existing") }

    /**
     * Asks what to add under [owner]; [present] are the node ids of the project's issues and pull requests, left out
     * of the search.
     */
    fun show(
        project: Project,
        repo: RepoCoordinates,
        scope: CoroutineScope,
        owner: JComponent,
        present: Set<String>,
        onDraft: (title: String, body: String?) -> Unit,
        onExisting: (Candidate) -> Unit,
    ) {
        ChooserPopups.singleSelect(owner, MyMessageBundle.message("board.add.title"), Kind.entries, { MyMessageBundle.message(it.key) }) { kind ->
            when (kind) {
                Kind.DRAFT -> AddDraftDialog(project, onDraft).show()
                Kind.EXISTING -> searchPopup(project, repo, scope, owner, present, onExisting)
            }
        }
    }

    /** Searches the repository's issues and pull requests; Enter or a double-click adds one. */
    private fun searchPopup(project: Project, repo: RepoCoordinates, scope: CoroutineScope, owner: JComponent, present: Set<String>, onChosen: (Candidate) -> Unit) =
        SearchPopup.show(
            owner, scope,
            title = MyMessageBundle.message("board.add.existing.title", repo.fullName),
            placeholder = MyMessageBundle.message("board.add.search.empty"),
            nothingFound = MyMessageBundle.message("board.add.search.none"),
            search = { text ->
                coroutineScope {
                    val issues = async { project.service<IssuesRepository>().searchIssues(repo, ItemSearch.query(repo.fullName, text, false)).items }
                    val pullRequests = async { project.service<PullRequestsRepository>().searchPullRequests(repo, ItemSearch.query(repo.fullName, text, true)).items }
                    ItemSearch.merge(
                        text,
                        issues.await().map { Candidate(it.id, it.number, it.title, false) },
                        pullRequests.await().map { Candidate(it.id, it.number, it.title, true) },
                        present,
                    )
                }
            },
            present = { SearchPopup.Presentation(it.title, "#${it.number}", if (it.pullRequest) GHInPlaceIcons.PullRequestOpen else GHInPlaceIcons.IssueOpen) },
            onChosen = onChosen,
        )
}

/**
 * A draft item: a title and a Markdown body. Not modal, since the Markdown preview can't render under a modal
 * dialog.
 */
internal class AddDraftDialog(project: Project, private val onAdd: (title: String, body: String?) -> Unit) :
    DialogWrapper(project, true, IdeModalityType.MODELESS) {
    private val titleField = JBTextField()
    private val bodyEditor = MarkdownEditor(project, disposable, fileName = "draft.md")

    init {
        title = MyMessageBundle.message("board.add.draft.title")
        setOKButtonText(MyMessageBundle.message("board.add.draft.ok"))
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("board.add.draft.name")) { cell(titleField).align(AlignX.FILL).focused() }
        row { cell(bodyEditor.component).align(Align.FILL) }.resizableRow()
    }.apply { preferredSize = JBUI.size(560, 380) }

    override fun getPreferredFocusedComponent(): JComponent = titleField

    override fun doValidate(): ValidationInfo? =
        if (titleField.text.isBlank()) ValidationInfo(MyMessageBundle.message("board.add.draft.missing"), titleField) else null

    override fun doOKAction() {
        if (doValidate() != null) return
        onAdd(titleField.text.trim(), bodyEditor.text.takeIf { it.isNotBlank() })
        super.doOKAction()
    }
}
