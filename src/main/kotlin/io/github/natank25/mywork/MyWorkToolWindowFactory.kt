package io.github.natank25.mywork

import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.MyWorkApi
import io.github.natank25.auth.GitHubAuthService
import kotlinx.coroutines.cancel

class MyWorkToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val scope = project.service<PluginScope>().childScope()
        val viewModel = MyWorkViewModel(scope) { server ->
            MyWorkApi(GitHubGraphQLClient(server, token = { project.service<GitHubAuthService>().token(server) })).myWork()
        }
        val panel = MyWorkPanel(project, scope, viewModel)
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        content.setDisposer(Disposer.newDisposable("GH InPlace my work").also { Disposer.register(it) { scope.cancel() } })
        content.preferredFocusableComponent = panel.tree
        toolWindow.contentManager.addContent(content)
    }
}
