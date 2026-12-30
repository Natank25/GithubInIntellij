package io.github.natank25.notifications

import io.github.natank25.ui.RightClickSelection
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.CollectionComboBoxModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.render.RenderingUtil
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsNavigator
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.ToolTipManager
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreeCellRenderer
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/**
 * The "GitHub Notifications" tool window: the inbox with filters, newest first, as a tree. A notification's grey
 * text is what happened on it lately ([ThreadActivity.summary]); expanding an issue or pull request shows its events
 * since the last read, with a divider before the ones already seen, and a CI notification its run's failed jobs.
 * Expanding marks it read. Opening a notification (double-click, Enter) marks it read too; issues and pull requests
 * open in their tab, the rest in the browser.
 */
class NotificationsPanel(private val project: Project, scope: CoroutineScope) : BorderLayoutPanel() {
    private val service = project.service<GitHubNotificationsService>()
    private val viewModel = service.viewModel
    private val root = DefaultMutableTreeNode()
    private val model = DefaultTreeModel(root)
    val tree = Tree(model).apply {
        isRootVisible = false
        showsRootHandles = true
        // Rows as tall as their renderer: events with an excerpt take two lines.
        rowHeight = 0
        // A double-click opens; the arrow (or the arrow keys) expands.
        toggleClickCount = 0
        // Rebuilt and re-expanded on changes: the view stays where the user scrolled.
        scrollsOnExpand = false
        putClientProperty(AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED, true)
        selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
        cellRenderer = NotificationTreeRenderer({ viewModel.state.value })
    }
    private val showRead = JBCheckBox(MyMessageBundle.message("notifications.show.read"))
    private val participating = JBCheckBox(MyMessageBundle.message("notifications.participating"))
    private val repositoryCombo = ComboBox<String?>().apply {
        renderer = object : ColoredListCellRenderer<String?>() {
            override fun customizeCellRenderer(list: JList<out String?>, value: String?, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value?.let(::plainForSwing) ?: MyMessageBundle.message("notifications.repository.all"))
            }
        }
    }
    private val markAllRead = ActionLink(MyMessageBundle.message("notifications.mark.all.read")) { viewModel.markAllRead() }
    private val errorLabel = JBLabel().apply {
        foreground = NamedColorUtil.getErrorForeground()
        border = JBUI.Borders.empty(0, 8, 4, 8)
    }
    private val revealedBanner = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(3))).apply {
        background = JBUI.CurrentTheme.Banner.INFO_BACKGROUND
        border = JBUI.Borders.customLineTop(JBUI.CurrentTheme.Banner.INFO_BORDER_COLOR)
        add(JBLabel(MyMessageBundle.message("notifications.revealed")))
        add(ActionLink(MyMessageBundle.message("notifications.revealed.clear")) {
            viewModel.setFilter(viewModel.state.value.filter.copy(repository = null))
        })
        add(ActionLink(MyMessageBundle.message("notifications.revealed.hide")) { viewModel.hideRevealed() })
        isVisible = false
    }
    private val scrollPane = JBScrollPane(tree).apply { border = JBUI.Borders.customLineTop(JBColor.border()) }
    private var updating = false

    /** The tree is being rebuilt: its expansion events aren't the user's. */
    private var rebuilding = false

    init {
        val refresh = object : DumbAwareAction(MyMessageBundle.message("notifications.refresh"), null, AllIcons.Actions.Refresh) {
            override fun actionPerformed(e: AnActionEvent) = viewModel.refresh()
        }
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, DefaultActionGroup(refresh), true).apply { targetComponent = this@NotificationsPanel }
        addToTop(BorderLayoutPanel().apply {
            addToCenter(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4))).apply {
                add(showRead)
                add(participating)
                add(repositoryCombo)
                add(markAllRead)
            })
            addToRight(toolbar.component)
            addToBottom(BorderLayoutPanel().apply {
                addToTop(errorLabel)
                addToBottom(revealedBanner)
            })
        })
        addToCenter(scrollPane)
        ToolTipManager.sharedInstance().registerComponent(tree)

        showRead.addActionListener { if (!updating) setFilter() }
        participating.addActionListener { if (!updating) setFilter() }
        repositoryCombo.addActionListener { if (!updating) setFilter() }
        tree.addTreeExpansionListener(object : TreeExpansionListener {
            override fun treeExpanded(event: TreeExpansionEvent) {
                if (!rebuilding) notificationAt(event.path)?.let { viewModel.expand(it.id) }
            }

            override fun treeCollapsed(event: TreeExpansionEvent) {
                if (!rebuilding) notificationAt(event.path)?.let { viewModel.collapse(it.id) }
            }
        })
        tree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount != 2 || e.button != MouseEvent.BUTTON1) return
                val path = tree.getPathForLocation(e.x, e.y) ?: return
                activate(path)
            }
        })
        tree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) tree.selectionPath?.let(::activate)
            }
        })
        RightClickSelection.install(tree)
        PopupHandler.installPopupMenu(tree, popupGroup(), PLACE)

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        scope.launch(Dispatchers.EDT) { service.revealRequests.collect { applyReveal(viewModel.state.value) } }
        scope.launch(Dispatchers.EDT) {
            viewModel.failures.collect { failure ->
                val key = when (failure.action) {
                    NotificationAction.READ -> "notifications.read.failed"
                    NotificationAction.DONE -> "notifications.done.failed"
                    NotificationAction.UNSUBSCRIBE -> "notifications.unsubscribe.failed"
                    NotificationAction.ALL_READ -> "notifications.all.read.failed"
                }
                notifyFailure(project, MyMessageBundle.message(key), failure.error)
            }
        }
    }

    private fun setFilter() = viewModel.setFilter(NotificationsFilter(showRead.isSelected, participating.isSelected, repositoryCombo.selectedItem as String?))

    /** What the tree was last built from: it is built again when this changes. */
    private var shown: List<Any?>? = null

    private fun render(state: NotificationsState) {
        updating = true
        try {
            showRead.isSelected = state.filter.showRead
            participating.isSelected = state.filter.participating
            val repositories = listOf<String?>(null) + (state.repositories + listOfNotNull(state.filter.repository)).distinct()
            if ((repositoryCombo.model as? CollectionComboBoxModel<String?>)?.items != repositories) {
                repositoryCombo.model = CollectionComboBoxModel(repositories)
            }
            repositoryCombo.selectedItem = state.filter.repository
            val visible = state.visible
            val key = listOf(visible, state.expanded, state.subjects, state.viewer)
            if (key != shown) {
                shown = key
                rebuild(state)
            }
            markAllRead.isEnabled = visible.any { it.unread }
            revealedBanner.isVisible = state.shownDespiteFilter
            tree.setPaintBusy(state.loading)
            tree.emptyText.text = when {
                state.error != null -> errorText(state.error)
                !state.loaded -> MyMessageBundle.message("notifications.loading")
                state.filter.showRead -> MyMessageBundle.message("notifications.empty.all")
                else -> MyMessageBundle.message("notifications.empty.unread")
            }
            errorLabel.text = state.error?.takeIf { visible.isNotEmpty() }?.let(::errorText).orEmpty()
            errorLabel.isVisible = errorLabel.text.isNotEmpty()
        } finally {
            updating = false
        }
        applyReveal(state)
    }

    /** The tree from [state], keeping the expanded rows (the view model's) and the selection. */
    private fun rebuild(state: NotificationsState) {
        val selected = tree.selectionPath?.let { path ->
            val node = path.lastPathComponent as? DefaultMutableTreeNode
            notificationAt(path)?.id?.let { id -> id to (if (node?.userObject is Child) node.parent.getIndex(node) else -1) }
        }
        val position = scrollPane.viewport.viewPosition
        rebuilding = true
        try {
            root.removeAllChildren()
            for (notification in state.visible) {
                val node = DefaultMutableTreeNode(notification)
                if (expandable(notification)) {
                    lines(state.expanded[notification.id]).forEach { node.add(DefaultMutableTreeNode(Child(notification, it), false)) }
                }
                root.add(node)
            }
            model.reload()
            for (i in 0 until root.childCount) {
                val node = root.getChildAt(i) as DefaultMutableTreeNode
                if ((node.userObject as GitHubNotification).id in state.expanded) tree.expandPath(TreePath(arrayOf(root, node)))
            }
            selected?.let { (id, child) -> pathOf(id, child)?.let { tree.selectionPath = it } }
            scrollPane.viewport.viewPosition = position
        } finally {
            rebuilding = false
        }
    }

    /** The path to thread [id]'s row, or to its [child]th line. */
    private fun pathOf(id: String, child: Int = -1): TreePath? {
        for (i in 0 until root.childCount) {
            val node = root.getChildAt(i) as DefaultMutableTreeNode
            if ((node.userObject as GitHubNotification).id != id) continue
            if (child < 0 || child >= node.childCount) return TreePath(arrayOf(root, node))
            return TreePath(arrayOf(root, node, node.getChildAt(child)))
        }
        return null
    }

    /**
     * Shows the threads a popup asked for, once the list has them: revealed past the filter, expanded (which marks
     * them read), the first selected. A request for threads no longer listed is dropped.
     */
    private fun applyReveal(state: NotificationsState) {
        val ids = service.revealRequests.value
        if (ids.isEmpty() || !state.loaded) return
        val listed = ids.filter { id -> state.threads.any { it.id == id } }
        if (listed.isEmpty()) {
            service.revealed(ids)
            return
        }
        val hidden = listed.filter { id -> state.visible.none { it.id == id } }
        if (hidden.isNotEmpty()) {
            // Shown at the next render.
            viewModel.reveal(hidden)
            return
        }
        service.revealed(ids)
        for (id in listed) {
            val path = pathOf(id) ?: continue
            if (expandable(path.lastPathComponent.let { (it as DefaultMutableTreeNode).userObject as GitHubNotification })) tree.expandPath(path)
        }
        pathOf(listed.first())?.let {
            tree.selectionPath = it
            tree.scrollPathToVisible(it)
        }
        tree.requestFocusInWindow()
    }

    private fun notificationAt(path: TreePath?): GitHubNotification? = when (val value = (path?.lastPathComponent as? DefaultMutableTreeNode)?.userObject) {
        is GitHubNotification -> value
        is Child -> value.notification
        else -> null
    }

    /** A double-click or Enter: a workflow job shows its run in the Actions window; anything else opens the thread. */
    private fun activate(path: TreePath) {
        val value = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject
        val child = value as? Child
        if (child?.line is Line.Row && child.line.row is ThreadRow.Job) {
            val run = viewModel.state.value.expanded[child.notification.id]?.ci?.run
            val repo = NotificationOpener.repoOf(service.server, child.notification)
            if (run != null && repo != null) {
                project.service<ActionsNavigator>().showRun(repo, run)
                return
            }
        }
        notificationAt(path)?.let(::open)
    }

    /** A CI notification also expands: to its run's jobs. */
    private fun expandable(notification: GitHubNotification) = notification.subject == NotificationSubject.CHECK_SUITE ||
        (notification.number != null && (notification.subject == NotificationSubject.ISSUE || notification.subject == NotificationSubject.PULL_REQUEST))

    /** A 403 that names no scope is most likely a fine-grained token, which can't read notifications at all. */
    private fun errorText(error: GitHubApiError): String =
        if (error is GitHubApiError.Http && error.status == 403) MyMessageBundle.message("notifications.error.forbidden", error.message)
        else error.toUserMessage()

    private fun open(notification: GitHubNotification) = NotificationOpener.open(project, service.server, notification)

    private fun selectedNotification(): GitHubNotification? = notificationAt(tree.selectionPath)

    private fun popupGroup() = DefaultActionGroup().apply {
        add(selectedAction("notifications.action.open") { open(it) })
        add(selectedAction("notifications.action.browser", AllIcons.General.Web) {
            BrowserUtil.browse(it.webUrl)
            viewModel.markRead(it.id)
        })
        add(selectedAction("notifications.action.copy.link", AllIcons.Actions.Copy) { CopyPasteManager.getInstance().setContents(StringSelection(it.webUrl)) })
        addSeparator()
        add(selectedAction("notifications.action.read", visible = { it.unread }) { viewModel.markRead(it.id) })
        add(selectedAction("notifications.action.done", AllIcons.Actions.Checked) { viewModel.markDone(it.id) })
        add(selectedAction("notifications.action.unsubscribe") { viewModel.unsubscribe(it.id) })
    }

    private fun selectedAction(
        key: String,
        icon: javax.swing.Icon? = null,
        visible: (GitHubNotification) -> Boolean = { true },
        perform: (GitHubNotification) -> Unit,
    ) = object : DumbAwareAction(MyMessageBundle.message(key), null, icon) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabledAndVisible = selectedNotification()?.let(visible) == true
        }

        override fun actionPerformed(e: AnActionEvent) {
            selectedNotification()?.let(perform)
        }
    }

    /** A line under an expanded notification. */
    internal sealed interface Line {
        data class Row(val row: ThreadRow) : Line
        data object Loading : Line
        data class Failed(val error: GitHubApiError) : Line
        data object NoRun : Line
    }

    /** A tree node's value for a [line] of [notification]. */
    internal data class Child(val notification: GitHubNotification, val line: Line)

    /**
     * The rows: a notification's icon (what it is about in its state now, a badge for why it came; see
     * [NotificationIcons]), its title (bold while unread), then the repository, what happened and the time in grey;
     * its events with their icon, an excerpt on a second line; the divider before the events already seen.
     */
    internal class NotificationTreeRenderer(private val state: () -> NotificationsState) : TreeCellRenderer {
        private val line = LineRenderer()
        private val twoLines = TwoLines()
        private val divider = Divider()

        override fun getTreeCellRendererComponent(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean): Component {
            val item = (value as? DefaultMutableTreeNode)?.userObject
            val child = item as? Child
            val threadRow = (child?.line as? Line.Row)?.row
            if (threadRow is ThreadRow.Divider) return divider.apply { text = MyMessageBundle.message("notifications.event.last.read", DateFormats.texts.prettyDateTime(threadRow.lastReadAt)) }
            if (threadRow is ThreadRow.Event && threadRow.event.excerpt != null) {
                val s = state()
                return twoLines.show(tree, child, threadRow, s.viewer, selected, hasFocus)
            }
            line.state = state()
            return line.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus)
        }

        /** One-line rows: notifications, and the lines without an excerpt. */
        internal class LineRenderer : ColoredTreeCellRenderer() {
            var state = NotificationsState()

            override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
                toolTipText = null
                when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
                    is GitHubNotification -> notification(item)
                    is Child -> line(item)
                }
            }

            private fun notification(value: GitHubNotification) {
                val subjectState = state.stateOf(value.id)
                icon = NotificationIcons.of(value, subjectState)
                ipad = JBUI.insets(2, 0)
                append(plainForSwing(value.title), if (value.unread) SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
                val number = value.number?.let { " #$it" }.orEmpty()
                val activity = ThreadActivity.summary(value, state.subjects[value.id], state.viewer) ?: reasonText(value.reason)
                append("   ${plainForSwing(value.repository)}$number · ${plainForSwing(activity)} · ${DateFormats.texts.prettyDateTime(value.updatedAt)}",
                    SimpleTextAttributes.GRAYED_ATTRIBUTES)
                toolTipText = tooltip(value, subjectState)
            }

            private fun line(child: Child) {
                ipad = JBUI.insets(1, 0)
                when (val line = child.line) {
                    Line.Loading -> {
                        icon = AnimatedIcon.Default.INSTANCE
                        append(MyMessageBundle.message("notifications.event.loading"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    }
                    is Line.Failed -> {
                        icon = AllIcons.General.Error
                        append(MyMessageBundle.message("notifications.event.failed", line.error.toUserMessage()), SimpleTextAttributes.ERROR_ATTRIBUTES)
                    }
                    Line.NoRun -> append(MyMessageBundle.message("notifications.event.no.run"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                    is Line.Row -> when (val row = line.row) {
                        is ThreadRow.Event -> {
                            icon = NotificationIcons.eventIcon(row.event.kind, child.notification.subject)
                            append(plainForSwing(ThreadActivity.eventText(row.event, child.notification.repository, state.viewer)),
                                if (row.new) SimpleTextAttributes.REGULAR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES)
                            append("   ${DateFormats.texts.prettyDateTime(row.event.at)}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                        }
                        is ThreadRow.More -> {
                            icon = AllIcons.Actions.More
                            val key = if (row.newer) "notifications.event.more.new" else "notifications.event.earlier"
                            append(MyMessageBundle.message(key, row.count), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                            append("   ${MyMessageBundle.message("notifications.event.open.tab")}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                        }
                        is ThreadRow.Job -> {
                            icon = ActionsPanel.stateIcon(row.job.state)
                            append(plainForSwing(row.job.name))
                            append("   ${ActionsPanel.stateText(row.job.state)}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        }
                        ThreadRow.Empty -> append(MyMessageBundle.message("notifications.event.none"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                        is ThreadRow.Divider -> Unit
                    }
                }
            }
        }

        /** An event with its excerpt (the first line of a comment or review) under it. */
        private class TwoLines : JPanel(BorderLayout()) {
            private val top = SimpleColoredComponent()
            private val bottom = SimpleColoredComponent()

            init {
                isOpaque = false
                top.isOpaque = false
                bottom.isOpaque = false
                border = JBUI.Borders.empty(2, 0)
                add(top, BorderLayout.NORTH)
                add(bottom, BorderLayout.SOUTH)
            }

            fun show(tree: JTree, child: Child, row: ThreadRow.Event, viewer: String?, selected: Boolean, hasFocus: Boolean): JComponent {
                val foreground = RenderingUtil.getForeground(tree, selected)
                top.clear()
                bottom.clear()
                top.foreground = foreground
                bottom.foreground = foreground
                top.icon = NotificationIcons.eventIcon(row.event.kind, child.notification.subject)
                top.append(plainForSwing(ThreadActivity.eventText(row.event, child.notification.repository, viewer)),
                    if (row.new) SimpleTextAttributes.REGULAR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES)
                top.append("   ${DateFormats.texts.prettyDateTime(row.event.at)}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
                // Under the text, past the icon.
                bottom.ipad = JBUI.insetsLeft((top.icon?.iconWidth ?: 0) + top.iconTextGap)
                bottom.append("“${plainForSwing(row.event.excerpt.orEmpty())}”", SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES)
                toolTipText = null
                return this
            }
        }

        /** A dashed line with "last read …" at its end, between the new events and the ones already seen. */
        private class Divider : JComponent() {
            var text: String = ""

            override fun getPreferredSize(): Dimension {
                val metrics = getFontMetrics(font ?: UIUtil.getLabelFont())
                return Dimension(JBUI.scale(LINE) + metrics.stringWidth(text) + JBUI.scale(8), metrics.height + JBUI.scale(4))
            }

            override fun paintComponent(g: Graphics) {
                val g2 = g.create() as Graphics2D
                try {
                    g2.font = font ?: UIUtil.getLabelFont()
                    val metrics = g2.fontMetrics
                    val color = JBUI.CurrentTheme.Link.Foreground.ENABLED
                    g2.color = color
                    val y = height / 2
                    g2.stroke = BasicStroke(JBUI.scale(1).toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 1f, floatArrayOf(JBUI.scale(3).toFloat()), 0f)
                    g2.drawLine(0, y, JBUI.scale(LINE), y)
                    g2.drawString(text, JBUI.scale(LINE) + JBUI.scale(8), y + metrics.ascent / 2 - 1)
                } finally {
                    g2.dispose()
                }
            }

            companion object {
                private const val LINE = 220
            }
        }
    }

    companion object {
        private const val PLACE = "GHInPlace.Notifications"

        /** The lines of a notification expanded with [details]; a collapsed one gets a placeholder so it can expand. */
        internal fun lines(details: ThreadDetails?): List<Line> = when {
            details == null || details.loading -> listOf(Line.Loading)
            details.error != null -> listOf(Line.Failed(details.error))
            details.ci != null -> ThreadActivity.jobRows(details.ci.jobs).map(Line::Row)
            details.ciMissing -> listOf(Line.NoRun)
            else -> ThreadActivity.rows(details.info ?: SubjectInfo(null), details.lastReadAt).map(Line::Row)
        }

        /** The subject's state, GitHub's reason (why the user follows it, which the grey text no longer says) and unread. */
        internal fun tooltip(value: GitHubNotification, state: SubjectState?): String = listOfNotNull(
            NotificationIcons.stateText(value, state),
            reasonText(value.reason).replaceFirstChar { it.uppercase() },
            if (value.unread) MyMessageBundle.message("notifications.unread") else null,
        ).joinToString(" · ")

        /** GitHub's reasons in words; unknown ones as GitHub spells them. */
        fun reasonText(reason: String): String = REASONS[reason]?.let { MyMessageBundle.message("notifications.reason.$it") } ?: reason.replace('_', ' ')

        private val REASONS = mapOf(
            "approval_requested" to "approval", "assign" to "assign", "author" to "author", "ci_activity" to "ci",
            "comment" to "comment", "invitation" to "invitation", "manual" to "manual", "member_feature_requested" to "feature",
            "mention" to "mention", "review_requested" to "review", "security_alert" to "security",
            "security_advisory_credit" to "credit", "state_change" to "state", "subscribed" to "subscribed",
            "team_mention" to "team",
        )
    }
}
