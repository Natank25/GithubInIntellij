package io.github.natank25.projects.board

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
                Kind.EXISTING -> searchPopup(project, repo, scope, present, onExisting).showUnderneathOf(owner)
            }
        }
    }

    /** A search field over a list of the repository's issues and pull requests; Enter or a double-click adds one. */
    private fun searchPopup(project: Project, repo: RepoCoordinates, scope: CoroutineScope, present: Set<String>, onChosen: (Candidate) -> Unit): JBPopup {
        val model = CollectionListModel<Candidate>()
        val list = JBList(model).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            cellRenderer = CandidateRenderer()
        }
        val search = SearchTextField(false).apply { textEditor.emptyText.text = MyMessageBundle.message("board.add.search.empty") }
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
                if (wait) delay(SEARCH_DELAY_MS)
                try {
                    val issues = async { project.service<IssuesRepository>().searchIssues(repo, ItemSearch.query(repo.fullName, text, false)).items }
                    val pullRequests = async { project.service<PullRequestsRepository>().searchPullRequests(repo, ItemSearch.query(repo.fullName, text, true)).items }
                    val found = ItemSearch.merge(
                        text,
                        issues.await().map { Candidate(it.id, it.number, it.title, false) },
                        pullRequests.await().map { Candidate(it.id, it.number, it.title, true) },
                        present,
                    )
                    model.replaceAll(found)
                    list.emptyText.text = MyMessageBundle.message("board.add.search.none")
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

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = load(search.text, wait = true)
        })
        search.textEditor.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                when (e.keyCode) {
                    KeyEvent.VK_ENTER -> { choose(); e.consume() }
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
        list.emptyText.text = MyMessageBundle.message("board.add.search.loading")
        val content = BorderLayoutPanel().apply {
            addToTop(search)
            addToCenter(JBScrollPane(list).apply { border = JBUI.Borders.empty() })
            preferredSize = JBUI.size(420, 320)
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(content, search.textEditor)
            .setTitle(MyMessageBundle.message("board.add.existing.title", repo.fullName))
            .setRequestFocus(true)
            .setResizable(true)
            .setMovable(true)
            .setCancelOnClickOutside(true)
            .setCancelCallback { job?.cancel(); true }
            .createPopup()
        load("", wait = false)
        return popup
    }

    private class CandidateRenderer : ColoredListCellRenderer<Candidate>() {
        override fun customizeCellRenderer(list: JList<out Candidate>, value: Candidate?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            icon = if (value.pullRequest) GHInPlaceIcons.PullRequestOpen else GHInPlaceIcons.IssueOpen
            append("#${value.number}  ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            append(plainForSwing(value.title))
        }
    }

    private const val SEARCH_DELAY_MS = 300L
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
