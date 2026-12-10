package io.github.natank25.auth

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.settings.GitHubAccountConfigurable
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds a token for a server: the token saved in GH InPlace's settings first, then the `gh` CLI. When neither
 * has one, shows a single notification per server and fails with [GitHubApiError.Unauthorized].
 */
@Service(Service.Level.PROJECT)
class GitHubAuthService(private val project: Project) {
    private val provider: GitHubTokenProvider =
        TokenProviderChain(listOf(StoredTokenProvider { service<GitHubTokenStore>() }, GhCliTokenProvider()))

    private val notified = ConcurrentHashMap.newKeySet<String>()

    suspend fun token(server: GitHubServer): String {
        provider.token(server)?.let {
            notified.remove(server.host)
            return it
        }
        if (notified.add(server.host)) notifyLoginNeeded(server)
        throw GitHubApiException(GitHubApiError.Unauthorized)
    }

    private fun notifyLoginNeeded(server: GitHubServer) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP)
            .createNotification(
                MyMessageBundle.message("auth.login.needed.title"),
                MyMessageBundle.message("auth.login.needed.text", server.host),
                NotificationType.WARNING,
            )
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("auth.login.action")) {
                notified.remove(server.host)
                ShowSettingsUtil.getInstance().showSettingsDialog(project, GitHubAccountConfigurable::class.java)
            })
            .notify(project)
    }

    companion object {
        const val NOTIFICATION_GROUP = "GitHub Issues"
    }
}
