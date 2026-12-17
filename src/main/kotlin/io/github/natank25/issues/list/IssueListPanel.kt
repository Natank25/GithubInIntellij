package io.github.natank25.issues.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import io.github.natank25.ui.plainForSwing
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
    }, initialFilter = service<SavedFiltersService>().saved.start),
    Texts(
        loading = MyMessageBundle.message("issue.list.loading"),
        loadingMore = MyMessageBundle.message("issue.list.loading.more"),
        empty = MyMessageBundle.message("issue.list.empty"),
    ),
    ::IssueCellRenderer, IssueFilterBar(), "GHInPlace.IssueList", "GHInPlace.IssueList.Popup",
) {
    private val repository = project.service<IssuesRepository>()

    init {
        filterBar.setFilter(viewModel.state.value.filter)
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
        ActionManager.getInstance().getAction("GHInPlace.Issue.ShowGraph"),
        object : DumbAwareAction(MyMessageBundle.message("list.action.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) {
                val repo = viewModel.state.value.repo ?: return
                // Publishes IssuesChangedListener, which reloads both the list and the drop-downs.
                scope.launch { repository.refreshMetadata(repo) }
            }
        },
        SavedFiltersGroup(),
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

    private fun applyFilter(filter: IssueFilter) {
        filterBar.setFilter(filter)
        viewModel.setFilter(filter)
    }

    private val savedFilters get() = service<SavedFiltersService>()

    /** The toolbar's saved filters: apply one, save the current filter, rename, delete, and which the list starts with. */
    private inner class SavedFiltersGroup : ActionGroup(MyMessageBundle.message("issue.saved.title"), null, AllIcons.General.Filter), DumbAware {
        init {
            templatePresentation.isPopupGroup = true
        }

        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun update(e: AnActionEvent) {
            val applied = savedFilters.saved.matching(viewModel.state.value.filter)
            e.presentation.text = applied?.let { MyMessageBundle.message("issue.saved.title.applied", plainForSwing(it.name)) }
                ?: MyMessageBundle.message("issue.saved.title")
        }

        override fun getChildren(e: AnActionEvent?): Array<AnAction> {
            val saved = savedFilters.saved
            val current = viewModel.state.value.filter
            return buildList {
                saved.filters.forEach { filter ->
                    add(object : DumbAwareToggleAction() {
                        init {
                            templatePresentation.setText(plainForSwing(filter.name), false)
                        }
                        override fun getActionUpdateThread() = ActionUpdateThread.EDT
                        override fun isSelected(e: AnActionEvent) = filter.filter == viewModel.state.value.filter
                        override fun setSelected(e: AnActionEvent, state: Boolean) = applyFilter(if (state) filter.filter else IssueFilter())
                    })
                }
                if (saved.filters.isEmpty()) add(object : DumbAwareAction(MyMessageBundle.message("issue.saved.none")) {
                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun update(e: AnActionEvent) {
                        e.presentation.isEnabled = false
                    }
                    override fun actionPerformed(e: AnActionEvent) = Unit
                })
                add(Separator.getInstance())
                add(object : DumbAwareAction(MyMessageBundle.message("issue.saved.save")) {
                    override fun actionPerformed(e: AnActionEvent) = saveCurrent(current)
                })
                if (saved.filters.isNotEmpty()) {
                    add(namesGroup("issue.saved.rename", saved) { rename(it) })
                    add(namesGroup("issue.saved.delete", saved) { delete(it) })
                    add(startGroup(saved))
                }
            }.toTypedArray()
        }
    }

    private fun namesGroup(key: String, saved: SavedFilters, perform: (SavedFilter) -> Unit) =
        DefaultActionGroup(MyMessageBundle.message(key), true).apply {
            saved.filters.forEach { filter ->
                add(object : DumbAwareAction() {
                    init {
                        templatePresentation.setText(plainForSwing(filter.name), false)
                    }
                    override fun actionPerformed(e: AnActionEvent) = perform(filter)
                })
            }
        }

    /** Which filter the issue list opens with: open issues, or a saved one. */
    private fun startGroup(saved: SavedFilters) = DefaultActionGroup(MyMessageBundle.message("issue.saved.start"), true).apply {
        (listOf<SavedFilter?>(null) + saved.filters).forEach { filter ->
            add(object : DumbAwareToggleAction() {
                init {
                    templatePresentation.setText(filter?.name?.let(::plainForSwing) ?: MyMessageBundle.message("issue.saved.start.default"), false)
                }
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun isSelected(e: AnActionEvent) = savedFilters.saved.startName == filter?.name
                override fun setSelected(e: AnActionEvent, state: Boolean) = savedFilters.update { it.startWith(filter?.name) }
            })
        }
    }

    private fun saveCurrent(filter: IssueFilter) {
        val saved = savedFilters.saved
        val name = Messages.showInputDialog(project, MyMessageBundle.message("issue.saved.save.prompt"), MyMessageBundle.message("issue.saved.save.title"),
            null, saved.matching(filter)?.name.orEmpty(), NonBlankValidator)?.trim() ?: return
        val existing = saved.named(name)
        if (existing != null && existing.filter != filter && Messages.showYesNoDialog(project,
                MyMessageBundle.message("issue.saved.replace", existing.name), MyMessageBundle.message("issue.saved.save.title"),
                MyMessageBundle.message("issue.saved.replace.yes"), Messages.getCancelButton(), Messages.getQuestionIcon()) != Messages.YES) return
        savedFilters.update { it.save(name, filter) }
    }

    private fun rename(filter: SavedFilter) {
        val others = savedFilters.saved.filters.filterNot { it.name == filter.name }.map { it.name.lowercase() }.toSet()
        val validator = object : InputValidatorEx {
            override fun getErrorText(inputString: String): String? = when {
                inputString.isBlank() -> MyMessageBundle.message("issue.saved.name.empty")
                inputString.trim().lowercase() in others -> MyMessageBundle.message("issue.saved.name.taken")
                else -> null
            }
        }
        val name = Messages.showInputDialog(project, MyMessageBundle.message("issue.saved.save.prompt"), MyMessageBundle.message("issue.saved.rename.title"),
            null, filter.name, validator) ?: return
        savedFilters.update { it.rename(filter.name, name) }
    }

    private fun delete(filter: SavedFilter) {
        if (Messages.showYesNoDialog(project, MyMessageBundle.message("issue.saved.delete.confirm", filter.name), MyMessageBundle.message("issue.saved.delete.title"),
                MyMessageBundle.message("issue.saved.delete.yes"), Messages.getCancelButton(), Messages.getQuestionIcon()) != Messages.YES) return
        savedFilters.update { it.delete(filter.name) }
    }

    private object NonBlankValidator : InputValidatorEx {
        override fun getErrorText(inputString: String): String? = if (inputString.isBlank()) MyMessageBundle.message("issue.saved.name.empty") else null
    }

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
