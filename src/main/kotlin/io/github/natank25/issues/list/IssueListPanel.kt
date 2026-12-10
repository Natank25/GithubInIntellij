package io.github.natank25.issues.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.PopupHandler
import com.intellij.ui.ScrollPaneFactory
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.openapi.ui.ComboBox
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubAccountConfigurable
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.ListSelectionModel

/**
 * The issues tool window's content: toolbar, repository picker, filter bar and the paged issue list.
 * All coroutines run in [scope], which the owner cancels when the panel is disposed.
 */
class IssueListPanel(private val project: Project, private val scope: CoroutineScope) : BorderLayoutPanel(), UiDataProvider {
    private val repoContext = project.service<GitHubRepoContext>()
    private val repository = project.service<IssuesRepository>()

    val viewModel = IssueListViewModel(scope, repoContext.selected, IssueSearcher { repo, query, after ->
        repository.searchIssues(repo, query, after)
    })

    private val model = CollectionListModel<Issue>()
    internal val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = IssueCellRenderer(this)
    }
    private val filterBar = IssueFilterBar(viewModel::setFilter)
    private val repoPicker = ComboBox<RepoCoordinates>().apply {
        renderer = object : ColoredListCellRenderer<RepoCoordinates>() {
            override fun customizeCellRenderer(list: JList<out RepoCoordinates>, value: RepoCoordinates?, index: Int, selected: Boolean, hasFocus: Boolean) {
                value?.let { append(it.fullName) }
            }
        }
        isVisible = false
        addActionListener {
            if (!updatingRepoPicker) (selectedItem as? RepoCoordinates)?.let(repoContext::select)
        }
    }
    private val footerText = JBLabel().apply { foreground = com.intellij.util.ui.NamedColorUtil.getInactiveTextColor() }
    private val footerRetry = ActionLink(MyMessageBundle.message("issue.list.retry")) { retry() }
    private val footer = BorderLayoutPanel().apply {
        border = JBUI.Borders.empty(3, 8)
        addToCenter(footerText)
        addToRight(footerRetry)
    }
    private var updatingRepoPicker = false

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar("GHInPlace.IssueList", toolbarActions(), true)
        toolbar.targetComponent = this

        addToTop(BorderLayoutPanel().apply {
            addToTop(BorderLayoutPanel().apply {
                addToCenter(toolbar.component)
                addToRight(repoPicker)
            })
            addToBottom(filterBar)
        })
        addToCenter(ScrollPaneFactory.createScrollPane(list, true).apply {
            verticalScrollBar.addAdjustmentListener {
                val bar = verticalScrollBar
                if (bar.value + bar.visibleAmount >= bar.maximum - LOAD_MORE_THRESHOLD_PX) viewModel.loadMore()
            }
        })
        addToBottom(footer)

        installListInteractions()
        subscribe()
    }

    override fun uiDataSnapshot(sink: DataSink) {
        sink[IssueDataKeys.ISSUE] = list.selectedValue
        sink[IssueDataKeys.REPO] = viewModel.state.value.repo
    }

    private fun installListInteractions() {
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                list.selectedValue?.let(::openIssue)
                return true
            }
        }.installOn(list)
        list.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) list.selectedValue?.let(::openIssue)
            }
        })
        val popup = ActionManager.getInstance().getAction("GHInPlace.IssueList.Popup") as DefaultActionGroup
        PopupHandler.installPopupMenu(list, popup, "GHInPlace.IssueList.Popup")
    }

    private fun openIssue(issue: Issue) {
        viewModel.state.value.repo?.let { IssueEditorOpener.open(project, it, issue.number) }
    }

    private fun subscribe() {
        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        scope.launch(Dispatchers.EDT) { repoContext.repositories.collect(::updateRepoPicker) }
        scope.launch {
            repoContext.selected.collectLatest { repo -> if (repo != null) loadMetadata(repo) }
        }
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { repo, _ ->
            if (repo == viewModel.state.value.repo) {
                viewModel.refresh()
                scope.launch { loadMetadata(repo) }
            }
        })
    }

    private suspend fun loadMetadata(repo: RepoCoordinates) {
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

    private fun render(state: IssueListState) {
        val selectedId = list.selectedValue?.id
        if (model.items != state.issues) model.replaceAll(state.issues)
        selectedId?.let { id -> state.issues.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let(list::setSelectedIndex) }
        list.setPaintBusy(state.loading)
        filterBar.isVisible = state.repo != null
        updateEmptyText(state)
        updateFooter(state)
    }

    private fun updateEmptyText(state: IssueListState) {
        val text = list.emptyText.clear()
        val error = state.error
        when {
            state.repo == null -> text.appendText(MyMessageBundle.message("issue.list.no.repository"))
            state.loading -> text.appendText(MyMessageBundle.message("issue.list.loading"))
            error != null -> {
                text.appendText(error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES)
                if (error == GitHubApiError.Unauthorized) {
                    text.appendLine(MyMessageBundle.message("issue.list.open.settings"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, GitHubAccountConfigurable::class.java)
                    }
                }
                text.appendLine(MyMessageBundle.message("issue.list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { retry() }
            }
            else -> text.appendText(MyMessageBundle.message("issue.list.empty"))
        }
    }

    private fun updateFooter(state: IssueListState) {
        val loadMoreError = state.error?.takeIf { state.issues.isNotEmpty() }
        footerRetry.isVisible = loadMoreError != null
        footerText.icon = if (state.loadingMore) AnimatedIcon.Default.INSTANCE else null
        footerText.text = when {
            loadMoreError != null -> loadMoreError.toUserMessage()
            state.loadingMore -> MyMessageBundle.message("issue.list.loading.more")
            state.issues.isNotEmpty() -> MyMessageBundle.message("issue.list.count", state.issues.size, state.totalCount ?: state.issues.size)
            else -> ""
        }
        footer.isVisible = footerText.text.isNotEmpty()
    }

    private fun retry() {
        val state = viewModel.state.value
        if (state.issues.isNotEmpty() && state.hasMore) viewModel.loadMore() else viewModel.refresh()
    }

    private fun updateRepoPicker(repositories: List<RepoCoordinates>) {
        updatingRepoPicker = true
        try {
            repoPicker.removeAllItems()
            repositories.forEach(repoPicker::addItem)
            repoPicker.selectedItem = repoContext.selected.value
            repoPicker.isVisible = repositories.size > 1
        } finally {
            updatingRepoPicker = false
        }
    }

    private fun toolbarActions() = DefaultActionGroup(
        ActionManager.getInstance().getAction("GHInPlace.Issue.Create"),
        ActionManager.getInstance().getAction("GHInPlace.Project.OpenBoard"),
        object : DumbAwareAction(MyMessageBundle.message("issue.list.action.refresh"), null, AllIcons.Actions.Refresh) {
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
        text: String, icon: javax.swing.Icon,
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

    private companion object {
        const val LOAD_MORE_THRESHOLD_PX = 200
    }
}
