package io.github.natank25.issues.detail

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel
import java.beans.PropertyChangeListener
import javax.swing.JComponent

class IssueFileEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is IssueVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = IssueFileEditor(project, file as IssueVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.Issue"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class IssueFileEditor(project: Project, private val file: IssueVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = IssueDetailPanel(project, scope, file.repo, file.number, this, onIssue = { issue ->
        file.issue = issue
        FileEditorManagerEx.getInstanceEx(project).updateFilePresentation(file)
    })

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel.preferredFocus
    override fun getName() = "Issue"
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}
