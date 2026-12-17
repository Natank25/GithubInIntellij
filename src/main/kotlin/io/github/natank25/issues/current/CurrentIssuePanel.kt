package io.github.natank25.issues.current

import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.issues.notes.IssueNotes
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.JBFont
import com.intellij.ui.components.JBLabel
import com.intellij.ui.OnePixelSplitter
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.ide.util.PropertiesComponent
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.util.ui.components.BorderLayoutPanel
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.detail.IssueDetailPanel
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.issues.vcs.CurrentIssue
import io.github.natank25.issues.vcs.IssueBranches
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.search.SearchQualifiers
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.SearchPopup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import javax.swing.JComponent

/**
 * The "Current Issue" tool window: the issue of the checked-out branch in the issue view's compact layout, following
 * branch switches. Without one, a way to link one.
 */
class CurrentIssuePanel(private val project: Project, private val scope: CoroutineScope, private val parent: Disposable) :
    BorderLayoutPanel(), UiDataProvider {
    private val branches = project.service<IssueBranches>()
    private val repoContext = project.service<GitHubRepoContext>()
    private val placeholder = JBPanelWithEmptyText()
    private val body = BorderLayoutPanel()
    private val gitChanges = MutableStateFlow(0)

    /** What is shown: the issue's repository and number, or null for a message. */
    private var shown: Pair<RepoCoordinates, Int>? = null
    private var detail: IssueDetailPanel? = null
    private var detailScope: CoroutineScope? = null
    private var detailDisposable: Disposable? = null
    private var splitter: OnePixelSplitter? = null

    private var notesShown: Boolean
        get() = PropertiesComponent.getInstance().getBoolean(NOTES_SHOWN_KEY, true)
        set(value) = PropertiesComponent.getInstance().setValue(NOTES_SHOWN_KEY, value, true)

    val preferredFocus: JComponent get() = detail?.preferredFocus ?: this

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, toolbarActions(), true).apply { targetComponent = this@CurrentIssuePanel }
        addToTop(toolbar.component)
        addToCenter(body)
        body.addToCenter(placeholder)

        project.messageBus.connect(scope).subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener { gitChanges.update { it + 1 } })
        scope.launch(Dispatchers.EDT) {
            combine(branches.currentIssue, repoContext.selected, gitChanges) { issue, repo, _ -> issue to repo }.collect { (issue, repo) -> show(issue, repo) }
        }
    }

    override fun uiDataSnapshot(sink: DataSink) {
        val (repo, _) = shown ?: return
        sink[IssueDataKeys.REPO] = repo
        sink[IssueDataKeys.ISSUE] = detail?.viewModel?.state?.value?.detail?.issue
    }

    private fun show(issue: CurrentIssue?, repo: RepoCoordinates?) {
        if (issue != null && !issue.isPullRequest) {
            showIssue(issue.repo, issue.number)
            return
        }
        clearIssue()
        val text = placeholder.emptyText.clear()
        when {
            repo == null -> text.appendText(MyMessageBundle.message("list.no.repository"))
            issue != null -> {
                text.appendText(MyMessageBundle.message("current.issue.pull.request", issue.number))
                text.appendLine(MyMessageBundle.message("current.issue.open.pull.request"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                    PullRequestEditorOpener.open(project, issue.repo, issue.number)
                }
            }
            else -> {
                val branch = repoContext.gitRepositoryFor(repo)?.currentBranchName
                if (branch == null) {
                    text.appendText(MyMessageBundle.message("current.issue.no.branch"))
                } else {
                    text.appendText(MyMessageBundle.message("current.issue.none", branch))
                    text.appendLine(MyMessageBundle.message("current.issue.link"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { linkIssue(repo, branch) }
                }
            }
        }
        placeholder.repaint()
    }

    private fun showIssue(repo: RepoCoordinates, number: Int) {
        if (shown == repo to number) return
        clearIssue()
        shown = repo to number
        val childScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val disposable = Disposer.newDisposable(parent, "GH InPlace current issue #$number")
        val panel = IssueDetailPanel(project, childScope, repo, number, disposable, compact = true)
        detail = panel
        detailScope = childScope
        detailDisposable = disposable
        val split = OnePixelSplitter(true, NOTES_PROPORTION_KEY, 0.7f).apply {
            firstComponent = panel
            secondComponent = notesPanel(repo, number, disposable)
            secondComponent.isVisible = notesShown
        }
        splitter = split
        body.removeAll()
        body.addToCenter(split)
        body.revalidate()
        body.repaint()
    }

    /** The user's own notes on the issue, saved as they type (on this computer only). */
    private fun notesPanel(repo: RepoCoordinates, number: Int, disposable: Disposable): JComponent {
        val notes = service<IssueNotes>()
        val editor = MarkdownEditor(project, disposable, notes.get(repo, number), "notes-$number.md").apply {
            placeholder = MyMessageBundle.message("current.issue.notes.placeholder")
            addDocumentListener(object : DocumentListener {
                override fun documentChanged(event: DocumentEvent) = notes.set(repo, number, text)
            })
        }
        return BorderLayoutPanel().apply {
            addToTop(JBLabel(MyMessageBundle.message("current.issue.notes.title")).apply {
                font = JBFont.small().asBold()
                foreground = NamedColorUtil.getInactiveTextColor()
                border = JBUI.Borders.empty(6, 8, 4, 8)
                toolTipText = MyMessageBundle.message("current.issue.notes.tooltip")
            })
            addToCenter(editor.component)
        }
    }

    private fun clearIssue() {
        if (shown == null) return
        shown = null
        splitter = null
        detail = null
        detailScope?.cancel()
        detailScope = null
        detailDisposable?.let(Disposer::dispose)
        detailDisposable = null
        body.removeAll()
        body.addToCenter(placeholder)
        body.revalidate()
        body.repaint()
    }

    /**
     * Searches the repository's issues for [branch]: by title or number (any state), the open ones updated last when
     * nothing is typed.
     */
    private fun linkIssue(repo: RepoCoordinates, branch: String, button: JComponent? = null) {
        SearchPopup.show(
            button ?: this, scope,
            title = MyMessageBundle.message("current.issue.link.title", branch),
            placeholder = MyMessageBundle.message("current.issue.link.search"),
            nothingFound = MyMessageBundle.message("current.issue.link.none"),
            search = { text ->
                val issues = project.service<IssuesRepository>().searchIssues(repo, SearchQualifiers.picker(repo.fullName, text, pullRequests = false)).items
                val number = SearchQualifiers.typedNumber(text)
                issues.sortedBy { it.number != number }
            },
            present = { issue: Issue -> SearchPopup.Presentation(issue.title, "#${issue.number}", GHInPlaceIcons.forIssue(issue)) },
            centered = button == null,
        ) { issue -> branches.remember(repo, branch, issue.number) }
    }

    private fun toolbarActions() = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("list.action.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = detail != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                detail?.viewModel?.refresh()
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("current.issue.open.tab"), null, AllIcons.Actions.MoveToWindow) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = shown != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                shown?.let { (repo, number) -> IssueEditorOpener.open(project, repo, number) }
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("current.issue.open.browser"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = shown != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                shown?.let { (repo, number) -> BrowserUtil.browse("${repo.webUrl}/issues/$number") }
            }
        })
        add(object : DumbAwareToggleAction(MyMessageBundle.message("current.issue.notes.show"), null, AllIcons.Actions.Edit) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                super.update(e)
                e.presentation.isEnabled = shown != null
            }
            override fun isSelected(e: AnActionEvent) = notesShown
            override fun setSelected(e: AnActionEvent, state: Boolean) {
                notesShown = state
                splitter?.secondComponent?.isVisible = state
                splitter?.revalidate()
            }
        })
        ActionManager.getInstance().getAction("GHInPlace.Issue.Close")?.let(::add)
        addSeparator()
        add(object : DumbAwareAction(MyMessageBundle.message("current.issue.link.other"), null, AllIcons.General.Add) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = currentBranch() != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                val (repo, branch) = currentBranch() ?: return
                linkIssue(repo, branch, e.inputEvent?.component as? JComponent)
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("current.issue.unlink"), null, AllIcons.Actions.Cancel) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = shown != null && currentBranch() != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                val (repo, branch) = currentBranch() ?: return
                branches.forget(repo, branch)
            }
        })
    }

    private fun currentBranch(): Pair<RepoCoordinates, String>? {
        val repo = repoContext.selected.value ?: return null
        return repoContext.gitRepositoryFor(repo)?.currentBranchName?.let { repo to it }
    }

    companion object {
        private const val PLACE = "GHInPlace.CurrentIssue"
        private const val NOTES_SHOWN_KEY = "io.github.natank25.currentIssue.notesShown"
        private const val NOTES_PROPORTION_KEY = "io.github.natank25.currentIssue.notesProportion"
    }
}
