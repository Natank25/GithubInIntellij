package io.github.natank25.pullrequests.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequest
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchListPanel
import io.github.natank25.search.SearchPager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.Icon

/**
 * The pull requests tool window's content: toolbar, repository picker, filter bar and the paged list.
 * All coroutines run in [scope], which the owner cancels when the panel is disposed.
 */
class PullRequestListPanel(project: Project, scope: CoroutineScope) :
    SearchListPanel<PullRequestFilter, PullRequest, PullRequestFilterBar>(
        project, scope,
        PullRequestListViewModel(scope, project.service<GitHubRepoContext>().selected, SearchPager { repo, query, after ->
            project.service<PullRequestsRepository>().searchPullRequests(repo, query, after)
        }),
        Texts(
            loading = MyMessageBundle.message("pr.list.loading"),
            loadingMore = MyMessageBundle.message("pr.list.loading.more"),
            empty = MyMessageBundle.message("pr.list.empty"),
        ),
        ::PullRequestCellRenderer, PullRequestFilterBar(), "GHInPlace.PullRequestList", "GHInPlace.PullRequestList.Popup",
    ) {

    private val issues = project.service<IssuesRepository>()

    init {
        filterBar.onChange = viewModel::setFilter
        setToolbarActions(toolbarActions())
        val connection = project.messageBus.connect(scope)
        connection.subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { repo, _ ->
            if (repo == viewModel.state.value.repo) viewModel.refresh()
        })
        // Labels, users and milestones are shared with issues; refreshing them there reloads the drop-downs here.
        connection.subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { repo, number ->
            if (repo == viewModel.state.value.repo && number == null) scope.launch { loadMetadata(repo) }
        })
        start()
    }

    override fun uiDataSnapshot(sink: DataSink) {
        sink[PullRequestDataKeys.PULL_REQUEST] = list.selectedValue
        sink[IssueDataKeys.REPO] = viewModel.state.value.repo
    }

    /** Opens the pull request on GitHub until it has its own tab in the IDE (milestone P2). */
    override fun open(item: PullRequest) {
        val repo = viewModel.state.value.repo ?: return BrowserUtil.browse(item.url)
        PullRequestEditorOpener.open(project, repo, item.number)
    }

    override suspend fun loadMetadata(repo: RepoCoordinates) {
        try {
            val users = scope.async { issues.assignableUsers(repo) }
            val labels = scope.async { issues.labels(repo) }
            val loaded = users.await() to labels.await()
            withContext(Dispatchers.EDT) { filterBar.setMetadata(loaded.first, loaded.second) }
        } catch (_: GitHubApiException) {
            // The drop-downs keep their generic choices; the list itself reports the error.
        }
    }

    private fun toolbarActions() = DefaultActionGroup(
        ActionManager.getInstance().getAction("GHInPlace.PullRequest.Create"),
        object : DumbAwareAction(MyMessageBundle.message("list.action.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) {
                val repo = viewModel.state.value.repo ?: return
                viewModel.refresh()
                // Publishes IssuesChangedListener, which reloads the drop-downs.
                scope.launch { issues.refreshMetadata(repo) }
            }
        },
        presetToggle(MyMessageBundle.message("pr.list.preset.review.requested"), AllIcons.Actions.Preview,
            isOn = { it.review == ReviewFilter.REQUESTED_FROM_ME },
            apply = { f, on -> f.copy(review = if (on) ReviewFilter.REQUESTED_FROM_ME else ReviewFilter.ANY) }),
        presetToggle(MyMessageBundle.message("pr.list.preset.mine"), AllIcons.Actions.Edit,
            isOn = { it.author == PersonFilter.Me },
            apply = { f, on -> f.copy(author = if (on) PersonFilter.Me else PersonFilter.Any) }),
        presetToggle(MyMessageBundle.message("issue.list.preset.assigned"), AllIcons.General.User,
            isOn = { it.assignee == PersonFilter.Me },
            apply = { f, on -> f.copy(assignee = if (on) PersonFilter.Me else PersonFilter.Any) }),
        object : DumbAwareAction(MyMessageBundle.message("pr.list.action.browse.repo"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = viewModel.state.value.repo != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                viewModel.state.value.repo?.let { BrowserUtil.browse("${it.webUrl}/pulls") }
            }
        },
    )

    private fun presetToggle(
        text: String, icon: Icon,
        isOn: (PullRequestFilter) -> Boolean, apply: (PullRequestFilter, Boolean) -> PullRequestFilter,
    ) = object : DumbAwareToggleAction(text, null, icon) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun isSelected(e: AnActionEvent) = isOn(viewModel.state.value.filter)
        override fun setSelected(e: AnActionEvent, state: Boolean) {
            val next = apply(viewModel.state.value.filter, state)
            filterBar.setFilter(next)
            viewModel.setFilter(next)
        }
    }
}
