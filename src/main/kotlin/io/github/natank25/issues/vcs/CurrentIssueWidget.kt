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
import io.github.natank25.issues.detail.IssueEditorOpener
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

/** "#17 Crash when opening settings" in the status bar while the branch of issue 17 is checked out. */
class CurrentIssueWidget(private val project: Project, scope: CoroutineScope) : StatusBarWidget, StatusBarWidget.TextPresentation {
    @Volatile private var text = ""
    @Volatile private var tooltip: String? = null
    @Volatile private var current: CurrentIssue? = null
    private var statusBar: StatusBar? = null
    private val changes = MutableStateFlow(0)

    init {
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { _, _ -> changes.update { it + 1 } })
        scope.launch {
            combine(project.service<IssueBranches>().currentIssue, changes) { issue, _ -> issue }.collectLatest { issue ->
                current = issue
                show(issue?.let { "#${it.number}" }.orEmpty(), issue?.let { MyMessageBundle.message("issue.widget.tooltip", it.number, it.branch) })
                if (issue == null) return@collectLatest
                try {
                    val summary = project.service<IssuesRepository>().issueSummary(issue.repo, issue.number)
                    val title = if (summary.title.length > MAX_TITLE) summary.title.take(MAX_TITLE) + "…" else summary.title
                    show("#${issue.number} $title", MyMessageBundle.message("issue.widget.tooltip.title", issue.number, summary.title, issue.branch))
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
        current?.let { IssueEditorOpener.open(project, it.repo, it.number) }
    }

    companion object {
        const val ID = "GHInPlace.CurrentIssue"
        private const val MAX_TITLE = 30
    }
}
