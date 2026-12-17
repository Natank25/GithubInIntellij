package io.github.natank25.search

import io.github.natank25.ui.RightClickSelection
import io.github.natank25.ui.LiveRefresh
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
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
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubAccountConfigurable
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel

/**
 * A tool window's paged search list: toolbar and repository picker, filter bar, the list (loading more as it
 * scrolls), a footer with the count, and the empty, loading and error states. Subclasses call [start] at the end
 * of their constructor, after [setToolbarActions].
 */
abstract class SearchListPanel<F, T : Any, B : JComponent>(
    protected val project: Project,
    protected val scope: CoroutineScope,
    val viewModel: SearchListViewModel<F, T>,
    private val texts: Texts,
    rendererFactory: (JList<T>) -> ListCellRenderer<T>,
    protected val filterBar: B,
    private val toolbarPlace: String,
    popupGroupId: String,
) : BorderLayoutPanel(), UiDataProvider {

    /** The messages that name what the list holds. */
    data class Texts(val loading: String, val loadingMore: String, val empty: String)

    protected val repoContext = project.service<GitHubRepoContext>()

    private val model = CollectionListModel<T>()
    val list: JBList<T> = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = rendererFactory(this)
    }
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
    private val toolbarRow = BorderLayoutPanel().apply { addToRight(repoPicker) }
    private val footerText = JBLabel().apply { foreground = NamedColorUtil.getInactiveTextColor() }
    private val footerRetry = ActionLink(MyMessageBundle.message("list.retry")) { retry() }
    private val footer = BorderLayoutPanel().apply {
        border = JBUI.Borders.empty(3, 8)
        addToCenter(footerText)
        addToRight(footerRetry)
    }
    private var updatingRepoPicker = false

    init {
        addToTop(BorderLayoutPanel().apply {
            addToTop(toolbarRow)
            addToBottom(filterBar)
        })
        addToCenter(ScrollPaneFactory.createScrollPane(list, true).apply {
            verticalScrollBar.addAdjustmentListener {
                val bar = verticalScrollBar
                if (bar.value + bar.visibleAmount >= bar.maximum - LOAD_MORE_THRESHOLD_PX) viewModel.loadMore()
            }
        })
        addToBottom(footer)

        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean {
                list.selectedValue?.let(::open)
                return true
            }
        }.installOn(list)
        list.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) list.selectedValue?.let(::open)
            }
        })
        RightClickSelection.install(list)
        (ActionManager.getInstance().getAction(popupGroupId) as? ActionGroup)?.let { PopupHandler.installPopupMenu(list, it, popupGroupId) }
    }

    /** Opens [item], on double-click or Enter. */
    protected abstract fun open(item: T)

    /** Loads drop-down choices for a newly selected repository; runs off the EDT. */
    protected open suspend fun loadMetadata(repo: RepoCoordinates) = Unit

    /** Called on the EDT after every state change, after the list itself is updated. */
    protected open fun onRendered(state: SearchListState<F, T>) = Unit

    protected fun setToolbarActions(actions: ActionGroup) {
        val toolbar = ActionManager.getInstance().createActionToolbar(toolbarPlace, actions, true)
        toolbar.targetComponent = this
        toolbarRow.addToCenter(toolbar.component)
    }

    protected fun start() {
        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        LiveRefresh.install(this, scope, viewModel::refreshQuietly)
        scope.launch(Dispatchers.EDT) { repoContext.repositories.collect(::updateRepoPicker) }
        scope.launch {
            repoContext.selected.collectLatest { repo -> if (repo != null) loadMetadata(repo) }
        }
    }

    private fun render(state: SearchListState<F, T>) {
        val selectedId = list.selectedValue?.let(viewModel.idOf)
        if (model.items != state.items) model.replaceAll(state.items)
        selectedId?.let { id -> state.items.indexOfFirst { viewModel.idOf(it) == id }.takeIf { it >= 0 }?.let(list::setSelectedIndex) }
        list.setPaintBusy(state.loading)
        filterBar.isVisible = state.repo != null
        updateEmptyText(state)
        updateFooter(state)
        onRendered(state)
    }

    private fun updateEmptyText(state: SearchListState<F, T>) {
        val text = list.emptyText.clear()
        val error = state.error
        when {
            state.repo == null -> text.appendText(MyMessageBundle.message("list.no.repository"))
            state.loading -> text.appendText(texts.loading)
            error != null -> {
                text.appendText(error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES)
                if (error == GitHubApiError.Unauthorized || error is GitHubApiError.MissingScopes) {
                    text.appendLine(MyMessageBundle.message("list.open.settings"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, GitHubAccountConfigurable::class.java)
                    }
                }
                text.appendLine(MyMessageBundle.message("list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { retry() }
            }
            else -> text.appendText(texts.empty)
        }
    }

    private fun updateFooter(state: SearchListState<F, T>) {
        val loadMoreError = state.error?.takeIf { state.items.isNotEmpty() }
        footerRetry.isVisible = loadMoreError != null
        footerText.icon = if (state.loadingMore) AnimatedIcon.Default.INSTANCE else null
        footerText.text = when {
            loadMoreError != null -> loadMoreError.toUserMessage()
            state.loadingMore -> texts.loadingMore
            state.items.isNotEmpty() -> MyMessageBundle.message("list.count", state.items.size, state.totalCount ?: state.items.size)
            else -> ""
        }
        footer.isVisible = footerText.text.isNotEmpty()
    }

    private fun retry() {
        val state = viewModel.state.value
        if (state.items.isNotEmpty() && state.hasMore) viewModel.loadMore() else viewModel.refresh()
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

    private companion object {
        const val LOAD_MORE_THRESHOLD_PX = 200
    }
}
