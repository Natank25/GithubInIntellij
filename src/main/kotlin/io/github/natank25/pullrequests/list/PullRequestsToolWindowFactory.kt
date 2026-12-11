package io.github.natank25.pullrequests.list

import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel

class PullRequestsToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val scope = project.service<PluginScope>().childScope()
        val panel = PullRequestListPanel(project, scope)
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        content.setDisposer(Disposer.newDisposable("GH InPlace pull request list").also { Disposer.register(it) { scope.cancel() } })
        content.preferredFocusableComponent = panel.list
        toolWindow.contentManager.addContent(content)
    }
}
