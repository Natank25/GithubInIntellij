package io.github.natank25.issues.vcs

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.vcs.IssueNavigationConfiguration
import io.github.natank25.MyMessageBundle
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/** Offers once per project to make `#123` in commit messages and the log link to the repository's issues. */
class IssueLinksStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        val properties = PropertiesComponent.getInstance(project)
        val repoContext = project.service<GitHubRepoContext>()
        val repo = withTimeoutOrNull(2.minutes) { repoContext.selected.filterNotNull().first() } ?: return
        val configuration = IssueNavigationConfiguration.getInstance(project)
        val migratedLinks = IssueReferences.migrateLegacyNavigationLinks(
            configuration.links,
            repoContext.repositories.value,
            project.locationHash,
        )
        if (migratedLinks != null) {
            configuration.links = migratedLinks
            properties.setValue(ASKED_KEY, true)
            return
        }
        if (properties.getBoolean(ASKED_KEY)) return
        if (IssueReferences.hasNavigationLink(configuration.links, repo)) return

        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(MyMessageBundle.message("issue.links.offer.title"), MyMessageBundle.message("issue.links.offer.text", repo.fullName), NotificationType.INFORMATION)
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("issue.links.offer.add")) {
                properties.setValue(ASKED_KEY, true)
                if (!IssueReferences.hasNavigationLink(configuration.links, repo)) {
                    configuration.links = configuration.links + IssueReferences.navigationLink(repo, project.locationHash)
                }
            })
            .addAction(NotificationAction.createSimpleExpiring(MyMessageBundle.message("issue.links.offer.dismiss")) {
                properties.setValue(ASKED_KEY, true)
            })
            .notify(project)
    }

    private companion object {
        const val ASKED_KEY = "io.github.natank25.issueLinks.asked"
    }
}
