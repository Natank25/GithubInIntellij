package io.github.natank25.actions.trends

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
import io.github.natank25.api.RepoCoordinates
import kotlinx.coroutines.cancel
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/** The editor-tab "file" of one workflow's trends; from [WorkflowTrendsFiles]. */
class WorkflowTrendsVirtualFile internal constructor(val repo: RepoCoordinates, val workflowId: Long, val workflowName: String) :
    LightVirtualFile(MyMessageBundle.message("actions.trends.tab", workflowName), PlainTextFileType.INSTANCE, "") {
    /** The branch shown in the Actions window when the tab was opened, offered as a filter. */
    @Volatile
    var shownBranch: String? = null

    init {
        isWritable = false
    }
}

@Service(Service.Level.PROJECT)
class WorkflowTrendsFiles {
    private val files = ConcurrentHashMap<Pair<RepoCoordinates, Long>, WorkflowTrendsVirtualFile>()

    fun get(repo: RepoCoordinates, workflowId: Long, name: String): WorkflowTrendsVirtualFile =
        files.computeIfAbsent(repo to workflowId) { WorkflowTrendsVirtualFile(repo, workflowId, name) }
}

object WorkflowTrendsOpener {
    /** Opens the trends of [workflowId] (named [name]) in a tab, one per workflow. Call on the EDT. */
    fun open(project: Project, repo: RepoCoordinates, workflowId: Long, name: String, shownBranch: String?) {
        val file = project.service<WorkflowTrendsFiles>().get(repo, workflowId, name)
        if (shownBranch != null) file.shownBranch = shownBranch
        OpenFileDescriptor(project, file).navigate(true)
    }
}

class WorkflowTrendsEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is WorkflowTrendsVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = WorkflowTrendsEditor(project, file as WorkflowTrendsVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.WorkflowTrends"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class WorkflowTrendsEditor(project: Project, private val file: WorkflowTrendsVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = WorkflowTrendsPanel(project, scope, file)

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel
    override fun getName() = MyMessageBundle.message("actions.trends.editor.name")
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}
