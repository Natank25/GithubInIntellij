package io.github.natank25.issues.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchListPanel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.swing.Icon

/**
 * The issues tool window's content: toolbar, repository picker, filter bar and the paged issue list.
 * All coroutines run in [scope], which the owner cancels when the panel is disposed.
 */
class IssueListPanel(project: Project, scope: CoroutineScope) : SearchListPanel<IssueFilter, Issue, IssueFilterBar>(
    project, scope,
    IssueListViewModel(scope, project.service<GitHubRepoContext>().selected, IssueSearcher { repo, query, after ->
        project.service<IssuesRepository>().searchIssues(repo, query, after)
    }),
    Texts(
        loading = MyMessageBundle.message("issue.list.loading"),
        loadingMore = MyMessageBundle.message("issue.list.loading.more"),
        empty = MyMessageBundle.message("issue.list.empty"),
    ),
    ::IssueCellRenderer, IssueFilterBar(), "GHInPlace.IssueList", "GHInPlace.IssueList.Popup",
) {
    private val repository = project.service<IssuesRepository>()

    init {
        filterBar.onChange = viewModel::setFilter
        setToolbarActions(toolbarActions())
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { repo, _ ->
            if (repo == viewModel.state.value.repo) {
                viewModel.refresh()
                scope.launch { loadMetadata(repo) }
            }
        })
        start()
    }

    override fun uiDataSnapshot(sink: DataSink) {
        sink[IssueDataKeys.ISSUE] = list.selectedValue
        sink[IssueDataKeys.REPO] = viewModel.state.value.repo
    }

    override fun open(item: Issue) {
        viewModel.state.value.repo?.let { IssueEditorOpener.open(project, it, item.number) }
    }

    override suspend fun loadMetadata(repo: RepoCoordinates) {
        try {
            val users = scope.async { repository.assignableUsers(repo) }
            val labels = scope.async { repository.labels(repo) }
            val milestones = scope.async { repository.openMilestones(repo) }
            val loaded = Triple(users.await(), labels.await(), milestones.await())
            withContext(Dispatchers.EDT) { filterBar.setMetadata(loaded.first, loaded.second, loaded.third) }
        } catch (_: GitHubApiException) {
            // The drop-downs keep their generic choices; the list itself reports the error.
        }
    }

    private fun toolbarActions() = DefaultActionGroup(
        ActionManager.getInstance().getAction("GHInPlace.Issue.Create"),
        ActionManager.getInstance().getAction("GHInPlace.Project.OpenBoard"),
        object : DumbAwareAction(MyMessageBundle.message("list.action.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) {
                val repo = viewModel.state.value.repo ?: return
                // Publishes IssuesChangedListener, which reloads both the list and the drop-downs.
                scope.launch { repository.refreshMetadata(repo) }
            }
        },
        presetToggle(MyMessageBundle.message("issue.list.preset.assigned"), AllIcons.General.User,
            isOn = { it.assignee == PersonFilter.Me },
            apply = { f, on -> f.copy(assignee = if (on) PersonFilter.Me else PersonFilter.Any) }),
        presetToggle(MyMessageBundle.message("issue.list.preset.created"), AllIcons.Actions.Edit,
            isOn = { it.author == PersonFilter.Me },
            apply = { f, on -> f.copy(author = if (on) PersonFilter.Me else PersonFilter.Any) }),
        object : DumbAwareAction(MyMessageBundle.message("issue.list.action.browse.repo"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = viewModel.state.value.repo != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                viewModel.state.value.repo?.let { BrowserUtil.browse("${it.webUrl}/issues") }
            }
        },
    )

    private fun presetToggle(
        text: String, icon: Icon,
        isOn: (IssueFilter) -> Boolean, apply: (IssueFilter, Boolean) -> IssueFilter,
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
