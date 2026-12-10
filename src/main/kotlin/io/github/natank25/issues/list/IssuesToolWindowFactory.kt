package io.github.natank25.issues.list

import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.content.ContentFactory
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel

class IssuesToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val scope = project.service<PluginScope>().childScope()
        val panel = IssueListPanel(project, scope)
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        content.setDisposer(Disposer.newDisposable("GH InPlace issue list").also { Disposer.register(it) { scope.cancel() } })
        content.preferredFocusableComponent = panel.list
        toolWindow.contentManager.addContent(content)
    }
}
