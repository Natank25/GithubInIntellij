package io.github.natank25.projects.board

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import kotlinx.coroutines.cancel
import java.beans.PropertyChangeListener
import javax.swing.JComponent

/** The editor-tab "file" of the project board; one per IDE project, from [ProjectBoardFiles]. */
class ProjectBoardVirtualFile internal constructor() :
    LightVirtualFile(MyMessageBundle.message("board.tab.title"), PlainTextFileType.INSTANCE, "") {
    init {
        isWritable = false
    }
}

@Service(Service.Level.PROJECT)
class ProjectBoardFiles {
    val file: ProjectBoardVirtualFile by lazy { ProjectBoardVirtualFile() }
}

object ProjectBoardOpener {
    /** Opens the board's tab, or focuses it. Call on the EDT. */
    fun open(project: Project) {
        OpenFileDescriptor(project, project.service<ProjectBoardFiles>().file).navigate(true)
    }
}

class ProjectBoardEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is ProjectBoardVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = ProjectBoardEditor(project, file as ProjectBoardVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.ProjectBoard"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class ProjectBoardEditor(project: Project, private val file: ProjectBoardVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = ProjectBoardPanel(project, scope)

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel.preferredFocus
    override fun getName() = MyMessageBundle.message("board.tab.title")
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}
