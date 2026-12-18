package io.github.natank25.mywork

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import com.intellij.util.ui.tree.TreeUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.model.MyWork
import io.github.natank25.api.model.WorkItem
import io.github.natank25.api.model.WorkSection
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.pullrequests.list.PullRequestCellRenderer
import io.github.natank25.pullrequests.list.PullRequestDataKeys
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LiveRefresh
import io.github.natank25.ui.RightClickSelection
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

/**
 * The "GitHub My Work" tool window: pull requests waiting for the user's review, their own open pull requests and
 * the issues assigned to them, in every repository of the selected repository's server (github.com without one).
 */
class MyWorkPanel(private val project: Project, private val scope: CoroutineScope, private val viewModel: MyWorkViewModel) :
    BorderLayoutPanel(), UiDataProvider {

    /** A section's header row. */
    enum class Section(val key: String) {
        REVIEW_REQUESTS("mywork.section.reviews"), AUTHORED("mywork.section.authored"), ASSIGNED("mywork.section.assigned");

        fun of(work: MyWork): WorkSection = when (this) {
            REVIEW_REQUESTS -> work.reviewRequests
            AUTHORED -> work.authored
            ASSIGNED -> work.assigned
        }
    }

    private data class Header(val section: Section, val shown: Int, val total: Int)

    /** The row of a section without items. */
    private data class Empty(val section: Section)

    private val root = DefaultMutableTreeNode()
    val tree = Tree(DefaultTreeModel(root)).apply {
        isRootVisible = false
        showsRootHandles = true
        cellRenderer = Renderer()
        emptyText.text = MyMessageBundle.message("mywork.loading")
    }
    private val errorLabel = JBLabel().apply {
        foreground = NamedColorUtil.getErrorForeground()
        border = JBUI.Borders.empty(4, 8)
        isVisible = false
    }
    private var shown: MyWork? = null

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, toolbarActions(), true).apply { targetComponent = this@MyWorkPanel }
        addToTop(BorderLayoutPanel().apply {
            addToLeft(toolbar.component)
            addToBottom(errorLabel)
        })
        addToCenter(JBScrollPane(tree).apply { border = JBUI.Borders.empty() })

        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) selectedItem()?.let(::open)
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) selectedItem()?.let(::open)
            }
        })
        RightClickSelection.install(tree)
        PopupHandler.installPopupMenu(tree, ItemMenu(), PLACE)

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        scope.launch {
            project.service<GitHubRepoContext>().selected.map { it?.server ?: GitHubServer.GITHUB_COM }.distinctUntilChanged()
                .collect(viewModel::setServer)
        }
        val connection = project.messageBus.connect(scope)
        connection.subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { _, number -> if (number != null) viewModel.refreshQuietly() })
        connection.subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { _, _ -> viewModel.refreshQuietly() })
        LiveRefresh.install(this, scope, viewModel::refreshQuietly)
    }

    override fun uiDataSnapshot(sink: DataSink) {
        when (val item = selectedItem()) {
            is WorkItem.IssueItem -> sink[IssueDataKeys.ISSUE] = item.issue
            is WorkItem.PullRequestItem -> sink[PullRequestDataKeys.PULL_REQUEST] = item.pullRequest
            null -> return
        }
        sink[IssueDataKeys.REPO] = selectedItem()?.repo
    }

    private fun render(state: MyWorkState) {
        tree.setPaintBusy(state.loading)
        errorLabel.text = state.error?.takeIf { state.work != null }?.toUserMessage().orEmpty()
        errorLabel.isVisible = errorLabel.text.isNotEmpty()
        tree.emptyText.text = state.error?.toUserMessage() ?: MyMessageBundle.message("mywork.loading")
        if (state.work != shown) show(state.work)
    }

    /** Rebuilds the tree, keeping the selection and collapsed sections. */
    private fun show(work: MyWork?) {
        val selected = selectedItem()?.let { it.repo to it.number }
        val collapsed = root.children().toList().filterIsInstance<DefaultMutableTreeNode>()
            .filter { !tree.isExpanded(TreeUtil.getPathFromRoot(it)) }
            .mapNotNull { (it.userObject as? Header)?.section }.toSet()
        shown = work
        root.removeAllChildren()
        if (work != null) {
            for (section in Section.entries) {
                val part = section.of(work)
                val node = DefaultMutableTreeNode(Header(section, part.items.size, part.total))
                if (part.items.isEmpty()) node.add(DefaultMutableTreeNode(Empty(section), false))
                part.items.forEach { node.add(DefaultMutableTreeNode(it, false)) }
                root.add(node)
            }
        }
        (tree.model as DefaultTreeModel).reload()
        root.children().toList().filterIsInstance<DefaultMutableTreeNode>().forEach { node ->
            val path = TreeUtil.getPathFromRoot(node)
            if ((node.userObject as Header).section !in collapsed) tree.expandPath(path)
            node.children().toList().filterIsInstance<DefaultMutableTreeNode>()
                .firstOrNull { (it.userObject as? WorkItem)?.let { item -> item.repo to item.number } == selected }
                ?.let { tree.selectionPath = TreeUtil.getPathFromRoot(it) }
        }
    }

    private fun selectedItem(): WorkItem? = (tree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? WorkItem

    private fun open(item: WorkItem) = when (item) {
        is WorkItem.IssueItem -> IssueEditorOpener.open(project, item.repo, item.number)
        is WorkItem.PullRequestItem -> PullRequestEditorOpener.open(project, item.repo, item.number)
    }

    private fun toolbarActions() = DefaultActionGroup(
        object : DumbAwareAction(MyMessageBundle.message("list.action.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = viewModel.refresh()
        },
        object : DumbAwareAction(MyMessageBundle.message("mywork.action.browse"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) {
                val server = viewModel.state.value.server ?: return
                BrowserUtil.browse(server.webUrl.trimEnd('/') + "/pulls/review-requested")
            }
        },
    )

    /** The issue list's or the pull request list's menu, by the selected row. */
    private inner class ItemMenu : ActionGroup() {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun getChildren(e: AnActionEvent?): Array<AnAction> {
            val id = when (selectedItem()) {
                is WorkItem.IssueItem -> "GHInPlace.IssueList.Popup"
                is WorkItem.PullRequestItem -> "GHInPlace.PullRequestList.Popup"
                null -> return EMPTY_ARRAY
            }
            return arrayOf(ActionManager.getInstance().getAction(id))
        }
    }

    private class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
            when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
                is Header -> {
                    append(MyMessageBundle.message(item.section.key), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
                    append("  " + countText(item.shown, item.total), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                is Empty -> append(MyMessageBundle.message("${item.section.key}.empty"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                is WorkItem -> {
                    icon = when (item) {
                        is WorkItem.IssueItem -> GHInPlaceIcons.forIssue(item.issue)
                        is WorkItem.PullRequestItem -> GHInPlaceIcons.forPullRequest(item.pullRequest.state, item.pullRequest.isDraft)
                    }
                    append(plainForSwing(item.title))
                    append("   " + plainForSwing(detailsText(item)), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
            }
        }
    }

    companion object {
        const val PLACE = "GHInPlace.MyWork"

        /** "3", or "50 of 73" when GitHub found more than it sent. */
        fun countText(shown: Int, total: Int): String =
            if (total > shown) MyMessageBundle.message("mywork.count.more", shown.toString(), total.toString()) else shown.toString()

        /** "octo/hello#17 · updated Nov 2 · by mona · Approved"; the author only for pull requests. */
        fun detailsText(item: WorkItem): String {
            val parts = mutableListOf("${item.repo.fullName}#${item.number}", MyMessageBundle.message("mywork.updated", DateFormats.texts.prettyDate(item.updatedAt)))
            if (item is WorkItem.PullRequestItem) {
                val pr = item.pullRequest
                parts += MyMessageBundle.message("mywork.by", pr.author?.login ?: MyMessageBundle.message("issue.author.ghost"))
                if (pr.isDraft) parts += MyMessageBundle.message("pr.draft")
                else PullRequestCellRenderer.reviewText(pr.reviewDecision)?.let(parts::add)
                pr.checks?.let { parts += PullRequestCellRenderer.checksText(it) }
            }
            return parts.joinToString(" · ")
        }
    }
}
