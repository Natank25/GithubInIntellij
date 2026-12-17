package io.github.natank25.notifications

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
import com.intellij.ui.CollectionComboBoxModel
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel

/**
 * The "GitHub Notifications" tool window: the inbox with filters, newest first. Opening a notification marks it
 * read; issues and pull requests open in their tab, the rest in the browser.
 */
class NotificationsPanel(private val project: Project, scope: CoroutineScope) : BorderLayoutPanel() {
    private val service = project.service<GitHubNotificationsService>()
    private val viewModel = service.viewModel
    private val model = CollectionListModel<GitHubNotification>()
    val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = NotificationRenderer()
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
    private var updating = false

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
            addToBottom(errorLabel)
        })
        addToCenter(JBScrollPane(list).apply { border = JBUI.Borders.customLineTop(com.intellij.ui.JBColor.border()) })

        showRead.addActionListener { if (!updating) setFilter() }
        participating.addActionListener { if (!updating) setFilter() }
        repositoryCombo.addActionListener { if (!updating) setFilter() }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) list.selectedValue?.let(::open)
            }
        })
        list.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) list.selectedValue?.let(::open)
            }
        })
        PopupHandler.installPopupMenu(list, popupGroup(), PLACE)

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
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
            val selected = list.selectedValue?.id
            val visible = state.visible
            if (model.items != visible) {
                model.replaceAll(visible)
                visible.indexOfFirst { it.id == selected }.takeIf { it >= 0 }?.let { list.selectedIndex = it }
            }
            markAllRead.isEnabled = visible.any { it.unread }
            list.setPaintBusy(state.loading)
            list.emptyText.text = when {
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
    }

    /** A 403 that names no scope is most likely a fine-grained token, which can't read notifications at all. */
    private fun errorText(error: GitHubApiError): String =
        if (error is GitHubApiError.Http && error.status == 403) MyMessageBundle.message("notifications.error.forbidden", error.message)
        else error.toUserMessage()

    private fun open(notification: GitHubNotification) {
        val repo = repoOf(notification)
        val number = notification.number
        when {
            repo != null && number != null && notification.subject == NotificationSubject.ISSUE -> IssueEditorOpener.open(project, repo, number)
            repo != null && number != null && notification.subject == NotificationSubject.PULL_REQUEST -> PullRequestEditorOpener.open(project, repo, number)
            else -> BrowserUtil.browse(notification.webUrl)
        }
        viewModel.markRead(notification.id)
    }

    private fun repoOf(notification: GitHubNotification): RepoCoordinates? {
        val parts = notification.repository.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        return RepoCoordinates(service.server, parts[0], parts[1])
    }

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
            e.presentation.isEnabledAndVisible = list.selectedValue?.let(visible) == true
        }

        override fun actionPerformed(e: AnActionEvent) {
            list.selectedValue?.let(perform)
        }
    }

    /** Kind icon, title (bold while unread), then the repository, reason and time in grey. */
    private class NotificationRenderer : ColoredListCellRenderer<GitHubNotification>() {
        override fun customizeCellRenderer(list: JList<out GitHubNotification>, value: GitHubNotification?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            icon = iconOf(value.subject)
            border = JBUI.Borders.empty(3, 4)
            append(plainForSwing(value.title), if (value.unread) SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
            val number = value.number?.let { " #$it" }.orEmpty()
            append("   ${plainForSwing(value.repository)}$number · ${reasonText(value.reason)} · ${DateFormats.texts.prettyDateTime(value.updatedAt)}",
                SimpleTextAttributes.GRAYED_ATTRIBUTES)
            toolTipText = if (value.unread) MyMessageBundle.message("notifications.unread") else null
        }

        private fun iconOf(subject: NotificationSubject) = when (subject) {
            NotificationSubject.ISSUE -> GHInPlaceIcons.IssueOpen
            NotificationSubject.PULL_REQUEST -> GHInPlaceIcons.PullRequestOpen
            NotificationSubject.RELEASE -> AllIcons.Nodes.Tag
            NotificationSubject.DISCUSSION -> GHInPlaceIcons.Comment
            NotificationSubject.COMMIT -> AllIcons.Vcs.CommitNode
            NotificationSubject.CHECK_SUITE -> AllIcons.Actions.Execute
            NotificationSubject.OTHER -> AllIcons.General.Information
        }
    }

    companion object {
        private const val PLACE = "GHInPlace.Notifications"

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
