package io.github.natank25.pullrequests.detail

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel
import java.beans.PropertyChangeListener
import javax.swing.JComponent

class PullRequestFileEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is PullRequestVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor =
        PullRequestFileEditor(project, file as PullRequestVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.PullRequest"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class PullRequestFileEditor(project: Project, private val file: PullRequestVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = PullRequestDetailPanel(project, scope, file, this)

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel.preferredFocus
    override fun getName() = "Pull Request"
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}
