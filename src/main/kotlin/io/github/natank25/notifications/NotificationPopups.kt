package io.github.natank25.notifications

import com.intellij.ide.BrowserUtil
import com.intellij.notification.Notification
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.SystemNotifications
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.settings.GitHubNotificationsSettings

/** Opens a notification's issue or pull request tab (the browser for the rest) and marks it read. */
object NotificationOpener {
    fun open(project: Project, server: GitHubServer, notification: GitHubNotification) {
        val repo = repoOf(server, notification)
        val number = notification.number
        when {
            repo != null && number != null && notification.subject == NotificationSubject.ISSUE -> IssueEditorOpener.open(project, repo, number)
            repo != null && number != null && notification.subject == NotificationSubject.PULL_REQUEST -> PullRequestEditorOpener.open(project, repo, number)
            else -> BrowserUtil.browse(notification.webUrl)
        }
        project.service<GitHubNotificationsService>().viewModel.markRead(notification.id)
    }

    fun repoOf(server: GitHubServer, notification: GitHubNotification): RepoCoordinates? {
        val parts = notification.repository.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        return RepoCoordinates(server, parts[0], parts[1])
    }
}

/**
 * Popups for new notifications: an IDE balloon each (one summary past [MAX_SINGLE]), and the same as a desktop
 * notification, which the IDE shows only while it is in the background and its system notifications are on.
 * App-level, so a notification read by several open projects pops up once.
 */
@Service(Service.Level.APP)
class NotificationPopups {
    /** "server|thread|updatedAt" already shown, newest last. */
    private val shown = LinkedHashSet<String>()

    fun show(project: Project, server: GitHubServer, fresh: List<GitHubNotification>) {
        val settings = service<GitHubNotificationsSettings>().state
        if (!settings.popups) return
        val wanted = synchronized(shown) {
            fresh.filter { NewNotifications.wanted(it, settings.popupsOnlyDirect) && shown.add("${server.host}|${it.id}|${it.updatedAt}") }
                .also { while (shown.size > MAX_REMEMBERED) shown.remove(shown.first()) }
        }
        if (wanted.isEmpty()) return
        ApplicationManager.getApplication().invokeLater({
            if (project.isDisposed) return@invokeLater
            if (wanted.size > MAX_SINGLE) summary(project, wanted.size) else wanted.forEach { single(project, server, it) }
        }, project.disposed)
    }

    private fun single(project: Project, server: GitHubServer, notification: GitHubNotification) {
        val number = notification.number?.let { " #$it" }.orEmpty()
        val title = "${notification.repository}$number"
        val reason = NotificationsPanel.reasonText(notification.reason)
        val open = { NotificationOpener.open(project, server, notification) }
        group().createNotification(
            StringUtil.escapeXmlEntities(title),
            "${StringUtil.escapeXmlEntities(notification.title)}<br>${StringUtil.escapeXmlEntities(reason)}",
            NotificationType.INFORMATION,
        ).addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("notifications.popup.open")) { open() })
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("notifications.popup.read")) {
                project.service<GitHubNotificationsService>().viewModel.markRead(notification.id)
            })
            .notify(project)
        SystemNotifications.getInstance().notify(SYSTEM_NAME, title, "${notification.title} · $reason", open)
    }

    private fun summary(project: Project, count: Int) {
        val title = MyMessageBundle.message("notifications.popup.many", count)
        val show = { ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)?.activate(null); Unit }
        group().createNotification(StringUtil.escapeXmlEntities(title), "", NotificationType.INFORMATION)
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("notifications.popup.show")) { show() })
            .notify(project)
        SystemNotifications.getInstance().notify(SYSTEM_NAME, title, MyMessageBundle.message("notifications.popup.many.text"), show)
    }

    private fun group() = NotificationGroupManager.getInstance().getNotificationGroup(GROUP_ID)

    private companion object {
        const val GROUP_ID = "GitHub Inbox"
        const val SYSTEM_NAME = "GitHub notifications"
        const val TOOL_WINDOW_ID = "GitHub Notifications"
        const val MAX_SINGLE = 3
        const val MAX_REMEMBERED = 2000
    }
}
