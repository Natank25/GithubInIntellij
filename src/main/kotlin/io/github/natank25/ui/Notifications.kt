package io.github.natank25.ui

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubApiError
import io.github.natank25.auth.GitHubAuthService
import org.jetbrains.annotations.Nls

/** A balloon for a GitHub change that failed, e.g. "Could not close #17: GitHub login needed …". */
fun notifyFailure(project: Project, @Nls title: String, error: GitHubApiError) {
    NotificationGroupManager.getInstance()
        .getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
        .createNotification(title, error.toUserMessage(), NotificationType.ERROR)
        .notify(project)
}
