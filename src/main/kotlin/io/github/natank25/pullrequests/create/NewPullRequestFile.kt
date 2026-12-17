package io.github.natank25.pullrequests.create

import com.intellij.icons.AllIcons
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
import com.intellij.testFramework.LightVirtualFile
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.cancel
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/** The editor-tab "file" of the "New Pull Request" form of one repository; from [NewPullRequestFiles]. */
class NewPullRequestVirtualFile internal constructor(val repo: RepoCoordinates) :
    LightVirtualFile(MyMessageBundle.message("pr.create.tab", repo.name), PlainTextFileType.INSTANCE, "") {
    init {
        isWritable = false
    }
}

@Service(Service.Level.PROJECT)
class NewPullRequestFiles {
    private val files = ConcurrentHashMap<RepoCoordinates, NewPullRequestVirtualFile>()

    fun get(repo: RepoCoordinates): NewPullRequestVirtualFile = files.computeIfAbsent(repo) { NewPullRequestVirtualFile(it) }

    /** Forgets the form once its pull request is created, so the next one starts empty. */
    fun drop(repo: RepoCoordinates) {
        files.remove(repo)
    }
}

class NewPullRequestFileEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is NewPullRequestVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = NewPullRequestEditor(project, file as NewPullRequestVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.NewPullRequest"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class NewPullRequestEditor(project: Project, private val file: NewPullRequestVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val panel = NewPullRequestPanel(project, scope, file, this)

    override fun getComponent(): JComponent = panel
    override fun getPreferredFocusedComponent(): JComponent = panel.preferredFocus
    override fun getName() = "New Pull Request"
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun dispose() = scope.cancel()
}

/**
 * "New Pull Request": opens the form for the repository of the UI it was invoked from (the pull request list), else
 * the project's selected one, for the checked-out branch. In the list toolbar, the Git branch popup and the Git menu.
 */
class CreatePullRequestAction : DumbAwareAction() {
    init {
        templatePresentation.icon = AllIcons.General.Add
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && repository(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = repository(e) ?: return
        OpenFileDescriptor(project, project.service<NewPullRequestFiles>().get(repo)).navigate(true)
    }

    private fun repository(e: AnActionEvent): RepoCoordinates? =
        e.getData(IssueDataKeys.REPO) ?: e.project?.service<GitHubRepoContext>()?.selected?.value
}
