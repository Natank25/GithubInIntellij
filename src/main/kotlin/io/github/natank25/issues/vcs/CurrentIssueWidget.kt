package io.github.natank25.issues.vcs

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.current.CurrentIssueToolWindowFactory
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.event.MouseEvent
import com.intellij.util.Consumer

class CurrentIssueWidgetFactory : StatusBarWidgetFactory {
    override fun getId() = CurrentIssueWidget.ID
    override fun getDisplayName() = MyMessageBundle.message("issue.widget.name")
    override fun isAvailable(project: Project) = true
    override fun createWidget(project: Project, scope: CoroutineScope): StatusBarWidget = CurrentIssueWidget(project, scope)
}

/**
 * "#17 Crash when opening settings" in the status bar while the branch of issue 17 is checked out, "PR #12 ..." on a
 * branch checked out for pull request 12. A click shows the Current Issue tool window, or the pull request's tab.
 */
class CurrentIssueWidget(private val project: Project, scope: CoroutineScope) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile private var text = ""
    @Volatile private var tooltip: String? = null
    @Volatile private var current: CurrentIssue? = null
    private var statusBar: StatusBar? = null
    private val changes = MutableStateFlow(0)

    init {
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { _, _ -> changes.update { it + 1 } })
        project.messageBus.connect(scope).subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { _, _ -> changes.update { it + 1 } })
        scope.launch {
            combine(project.service<IssueBranches>().currentIssue, changes) { issue, _ -> issue }.collectLatest { issue ->
                current = issue
                val prefix = if (issue?.isPullRequest == true) MyMessageBundle.message("pr.widget.prefix") else ""
                val tooltipKey = if (issue?.isPullRequest == true) "pr.widget.tooltip" else "issue.widget.tooltip"
                show(issue?.let { "$prefix#${it.number}" }.orEmpty(), issue?.let { MyMessageBundle.message(tooltipKey, it.number, it.branch) })
                if (issue == null) return@collectLatest
                try {
                    val fullTitle = if (issue.isPullRequest) project.service<PullRequestsRepository>().pullRequestSummary(issue.repo, issue.number).title
                        else project.service<IssuesRepository>().issueSummary(issue.repo, issue.number).title
                    val title = if (fullTitle.length > MAX_TITLE) fullTitle.take(MAX_TITLE) + "…" else fullTitle
                    show("$prefix#${issue.number} $title", MyMessageBundle.message("$tooltipKey.title", issue.number, fullTitle, issue.branch))
                } catch (_: GitHubApiException) {
                    // Keep showing the number alone.
                }
            }
        }
    }

    private suspend fun show(newText: String, newTooltip: String?) {
        text = newText
        tooltip = newTooltip
        withContext(Dispatchers.EDT) { statusBar?.updateWidget(ID) }
    }

    override fun ID() = ID
    override fun install(statusBar: StatusBar) {
        this.statusBar = statusBar
    }

    override fun getPresentation(): StatusBarWidget.WidgetPresentation = this
    override fun getText() = text
    override fun getTooltipText() = tooltip
    override fun getAlignment() = Component.CENTER_ALIGNMENT
    override fun getClickConsumer() = Consumer<MouseEvent> {
        current?.let {
            if (it.isPullRequest) PullRequestEditorOpener.open(project, it.repo, it.number) else CurrentIssueToolWindowFactory.show(project)
        }
    }

    companion object {
        const val ID = "GHInPlace.CurrentIssue"
        private const val MAX_TITLE = 30
    }
}
