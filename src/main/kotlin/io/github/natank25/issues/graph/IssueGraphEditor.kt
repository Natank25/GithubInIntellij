package io.github.natank25.issues.graph

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.icons.AllIcons
import com.intellij.testFramework.LightVirtualFile
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JComponent

enum class IssueGraphTab { HIERARCHY, GRAPH }

/** Show [key] in the tab: in [tab], or where it has relations when null. [id] tells repeated requests apart. */
data class IssueGraphRequest(val key: IssueKey, val tab: IssueGraphTab?, val id: Int)

/** The editor-tab "file" of one repository's issue hierarchy and graph; from [IssueGraphFiles]. */
class IssueGraphVirtualFile internal constructor(val repo: RepoCoordinates) :
    LightVirtualFile(MyMessageBundle.message("issue.graph.tab", repo.name), PlainTextFileType.INSTANCE, "") {
    /** The latest issue to show, read by the open tab. */
    val requests = MutableStateFlow<IssueGraphRequest?>(null)

    init {
        isWritable = false
    }
}

@Service(Service.Level.PROJECT)
class IssueGraphFiles {
    private val files = ConcurrentHashMap<RepoCoordinates, IssueGraphVirtualFile>()

    fun get(repo: RepoCoordinates): IssueGraphVirtualFile = files.computeIfAbsent(repo) { IssueGraphVirtualFile(it) }
}

object IssueGraphOpener {
    private val ids = AtomicInteger()

    /** Opens the repository's issue graph tab, showing issue [number] when given. Call on the EDT. */
    fun open(project: Project, repo: RepoCoordinates, number: Int? = null, tab: IssueGraphTab? = null, issueRepo: RepoCoordinates = repo) {
        val file = project.service<IssueGraphFiles>().get(repo)
        if (number != null) file.requests.value = IssueGraphRequest(IssueKey(issueRepo, number), tab, ids.incrementAndGet())
        OpenFileDescriptor(project, file).navigate(true)
    }
}

class IssueGraphEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is IssueGraphVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = IssueGraphEditor(project, file as IssueGraphVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.IssueGraph"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class IssueGraphEditor(project: Project, private val file: IssueGraphVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = IssueGraphPanel(project, scope, file)

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel.preferredFocus
    override fun getName() = MyMessageBundle.message("issue.graph.editor.name")
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}

/**
 * "Issue Hierarchy and Graph": the repository of the list or issue view (else the selected one); shows the
 * selected or open issue in it when there is one.
 */
class ShowIssueGraphAction : DumbAwareAction() {
    init {
        templatePresentation.icon = AllIcons.Toolwindows.ToolWindowHierarchy
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible = project != null &&
            (e.getData(IssueDataKeys.REPO) ?: project.service<GitHubRepoContext>().selected.value) != null
        e.presentation.text = MyMessageBundle.message(if (e.getData(IssueDataKeys.ISSUE) != null) "issue.graph.action.show.issue" else "issue.graph.action")
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: project.service<GitHubRepoContext>().selected.value ?: return
        val issue = e.getData(IssueDataKeys.ISSUE)
        IssueGraphOpener.open(project, repo, issue?.number)
    }
}
