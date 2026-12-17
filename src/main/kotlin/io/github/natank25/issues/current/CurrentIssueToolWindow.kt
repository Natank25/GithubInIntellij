package io.github.natank25.issues.current

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ToolWindowType
import com.intellij.ui.content.ContentFactory
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel

class CurrentIssueToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        // "Undock" (sliding): floats over the editor and hides when the code gets the focus back; only the first time, so a later
        // choice of docked or floating stays.
        val properties = PropertiesComponent.getInstance()
        if (!properties.getBoolean(TYPE_SET_KEY)) {
            properties.setValue(TYPE_SET_KEY, true)
            toolWindow.setType(ToolWindowType.SLIDING, null)
        }
        val scope = project.service<PluginScope>().childScope()
        val disposable = Disposer.newDisposable("GH InPlace current issue").also { Disposer.register(it) { scope.cancel() } }
        val panel = CurrentIssuePanel(project, scope, disposable)
        val content = ContentFactory.getInstance().createContent(panel, null, false)
        content.setDisposer(disposable)
        content.preferredFocusableComponent = panel
        toolWindow.contentManager.addContent(content)
    }

    companion object {
        const val ID = "Current Issue"
        private const val TYPE_SET_KEY = "io.github.natank25.currentIssue.typeSet"

        fun show(project: Project) {
            ToolWindowManager.getInstance(project).getToolWindow(ID)?.activate(null)
        }
    }
}

/** "Show Current Issue": the Current Issue tool window. */
class ShowCurrentIssueAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        CurrentIssueToolWindowFactory.show(e.project ?: return)
    }
}
