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
import com.intellij.openapi.util.Key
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
 * App-level, so a notification read by several open projects pops up once. New activity on a thread says so, and
 * replaces the thread's balloon that is still showing, so a pull request that keeps changing shows one.
 */
@Service(Service.Level.APP)
class NotificationPopups {
    /** "server|thread|updatedAt" already shown, newest last. */
    private val shown = LinkedHashSet<String>()

    fun show(project: Project, server: GitHubServer, fresh: List<NewNotifications.Fresh>) {
        val settings = service<GitHubNotificationsSettings>().state
        if (!settings.popups) return
        val wanted = synchronized(shown) {
            fresh.filter {
                NewNotifications.wanted(it.notification, settings.popupsOnlyDirect) &&
                    shown.add("${server.host}|${it.notification.id}|${it.notification.updatedAt}")
            }
                .also { while (shown.size > MAX_REMEMBERED) shown.remove(shown.first()) }
        }
        if (wanted.isEmpty()) return
        ApplicationManager.getApplication().invokeLater({
            if (project.isDisposed) return@invokeLater
            if (wanted.size > MAX_SINGLE) summary(project, wanted.size) else wanted.forEach { single(project, server, it) }
        }, project.disposed)
    }

    private fun single(project: Project, server: GitHubServer, fresh: NewNotifications.Fresh) {
        val notification = fresh.notification
        val number = notification.number?.let { " #$it" }.orEmpty()
        val title = "${notification.repository}$number"
        val detail = detailText(fresh)
        val open = { NotificationOpener.open(project, server, notification) }
        val balloons = project.getUserData(BALLOONS) ?: HashMap<String, Notification>().also { project.putUserData(BALLOONS, it) }
        val key = "${server.host}|${notification.id}"
        balloons.remove(key)?.expire()
        val balloon = group().createNotification(
            StringUtil.escapeXmlEntities(title),
            "${StringUtil.escapeXmlEntities(notification.title)}<br>${StringUtil.escapeXmlEntities(detail)}",
            NotificationType.INFORMATION,
        )
        balloon.icon = NotificationIcons.of(notification, project.service<GitHubNotificationsService>().viewModel.state.value.subjectStates[notification.id])
        balloons[key] = balloon
        balloon.whenExpired { if (balloons[key] === balloon) balloons.remove(key) }
        balloon.addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("notifications.popup.open")) { open() })
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("notifications.popup.read")) {
                project.service<GitHubNotificationsService>().viewModel.markRead(notification.id)
            })
            .notify(project)
        SystemNotifications.getInstance().notify(SYSTEM_NAME, title, "${notification.title} · $detail", open)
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

    companion object {
        /** The second line: why the user gets the thread, or that it has new activity. */
        fun detailText(fresh: NewNotifications.Fresh): String {
            val reason = NotificationsPanel.reasonText(fresh.notification.reason)
            return if (fresh.update) MyMessageBundle.message("notifications.popup.updated", reason) else reason
        }

        /** The balloons still showing in a project, by "server|thread"; used on the EDT only. */
        private val BALLOONS = Key.create<HashMap<String, Notification>>("GHInPlace.NotificationBalloons")
        private const val GROUP_ID = "GitHub Inbox"
        private const val SYSTEM_NAME = "GitHub notifications"
        private const val TOOL_WINDOW_ID = "GitHub Notifications"
        private const val MAX_SINGLE = 3
        private const val MAX_REMEMBERED = 2000
    }
}
