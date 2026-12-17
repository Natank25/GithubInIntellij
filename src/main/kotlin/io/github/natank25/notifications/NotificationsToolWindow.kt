package io.github.natank25.notifications

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.BadgeIconSupplier
import com.intellij.ui.content.ContentFactory
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class NotificationsToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val scope = project.service<PluginScope>().childScope()
        val panel = NotificationsPanel(project, scope)
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        content.setDisposer(Disposer.newDisposable("GH InPlace notifications").also { Disposer.register(it) { scope.cancel() } })
        content.preferredFocusableComponent = panel.list
        toolWindow.contentManager.addContent(content)
        project.service<GitHubNotificationsService>().ensureStarted()
    }

    companion object {
        const val ID = "GitHub Notifications"
    }
}

/** Starts reading the inbox, and puts a dot on the tool window's button while there are unread notifications. */
class NotificationsStartupActivity : ProjectActivity {
    override suspend fun execute(project: Project) {
        // Tests must not reach the token chain or the network.
        if (ApplicationManager.getApplication().isUnitTestMode) return
        val service = project.service<GitHubNotificationsService>()
        val scope = project.service<PluginScope>().scope
        scope.launch {
            project.service<GitHubRepoContext>().selected.map { it?.server }.distinctUntilChanged().collect { service.ensureStarted() }
        }
        val badge = BadgeIconSupplier(IconLoader.getIcon("/icons/toolWindowNotifications.svg", NotificationsStartupActivity::class.java))
        scope.launch {
            service.viewModel.state.map { it.unreadCount }.distinctUntilChanged().collect { unread ->
                withContext(Dispatchers.EDT) {
                    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(NotificationsToolWindowFactory.ID) ?: return@withContext
                    toolWindow.setIcon(badge.getLiveIndicatorIcon(unread > 0))
                    toolWindow.stripeTitle = if (unread > 0) MyMessageBundle.message("notifications.stripe.unread", unread)
                    else MyMessageBundle.message("toolwindow.stripe.GitHub_Notifications")
                }
            }
        }
    }
}
