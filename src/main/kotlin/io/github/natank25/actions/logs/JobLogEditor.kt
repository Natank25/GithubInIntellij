package io.github.natank25.actions.logs

import com.intellij.openapi.application.EDT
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
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.beans.PropertyChangeListener
import java.util.concurrent.ConcurrentHashMap
import javax.swing.JComponent

/**
 * Jobs' logs split by step ([JobLogSections]), read with the job's steps; finished jobs' are kept (their log no
 * longer changes), the newest [MAX] of them.
 */
@Service(Service.Level.PROJECT)
class JobLogStore {
    private val finished = object : LinkedHashMap<Pair<RepoCoordinates, Long>, Pair<WorkflowJob, JobLogText>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<RepoCoordinates, Long>, Pair<WorkflowJob, JobLogText>>?) = size > MAX
    }

    /** Job [jobId]'s steps and its log; [job] when the caller has it already. */
    suspend fun read(api: ActionsApi, repo: RepoCoordinates, jobId: Long, job: WorkflowJob? = null): Pair<WorkflowJob, JobLogText> {
        synchronized(finished) { finished[repo to jobId] }?.let { return it }
        val known = job ?: api.job(repo, jobId)
        val log = api.jobLog(repo, jobId)
        val result = known to withContext(Dispatchers.Default) { JobLogSections.parse(log, known.steps) }
        if (known.state.finished) synchronized(finished) { finished[repo to jobId] = result }
        return result
    }

    companion object {
        const val MAX = 20
    }
}

/** The editor-tab "file" of one job's log; from [JobLogFiles]. */
class JobLogVirtualFile internal constructor(val repo: RepoCoordinates, val jobId: Long, val jobName: String, @Volatile var api: ActionsApi) :
    LightVirtualFile(MyMessageBundle.message("actions.log.file", jobName.replace('/', '-')), PlainTextFileType.INSTANCE, "") {
    init {
        isWritable = false
    }
}

@Service(Service.Level.PROJECT)
class JobLogFiles {
    private val files = ConcurrentHashMap<Pair<RepoCoordinates, Long>, JobLogVirtualFile>()

    fun get(repo: RepoCoordinates, jobId: Long, name: String, api: ActionsApi): JobLogVirtualFile =
        files.computeIfAbsent(repo to jobId) { JobLogVirtualFile(repo, jobId, name, api) }.also { it.api = api }
}

object JobLogOpener {
    /** Opens job [jobId]'s log (named [name]) in a tab, one per job. Call on the EDT. */
    fun open(project: Project, api: ActionsApi, repo: RepoCoordinates, jobId: Long, name: String) {
        OpenFileDescriptor(project, project.service<JobLogFiles>().get(repo, jobId, name, api)).navigate(true)
    }
}

class JobLogEditorProvider : FileEditorProvider, DumbAware {
    override fun accept(project: Project, file: VirtualFile) = file is JobLogVirtualFile
    override fun acceptRequiresReadAction() = false
    override fun createEditor(project: Project, file: VirtualFile): FileEditor = JobLogEditor(project, file as JobLogVirtualFile)
    override fun getEditorTypeId() = "GHInPlace.JobLog"
    override fun getPolicy() = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

class JobLogEditor(project: Project, private val file: JobLogVirtualFile) : UserDataHolderBase(), FileEditor {
    private val scope = project.service<PluginScope>().childScope()
    private val view = JobLogView(project, this)

    init {
        view.showMessage(MyMessageBundle.message("actions.log.loading"))
        scope.launch(Dispatchers.EDT) {
            try {
                val (_, log) = project.service<JobLogStore>().read(file.api, file.repo, file.jobId)
                view.show(log)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubApiException) {
                view.showMessage(MyMessageBundle.message("actions.log.failed.detail", file.jobName, e.error.toUserMessage()))
            }
        }
    }

    override fun getComponent(): JComponent = view
    override fun getPreferredFocusedComponent(): JComponent = view
    override fun getName() = MyMessageBundle.message("actions.log.editor.name")
    override fun getFile(): VirtualFile = file
    override fun setState(state: FileEditorState) = Unit
    override fun isModified() = false
    override fun isValid() = true
    override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
    override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
    /** The view's editor is released as this editor's child. */
    override fun dispose() = scope.cancel()
}
