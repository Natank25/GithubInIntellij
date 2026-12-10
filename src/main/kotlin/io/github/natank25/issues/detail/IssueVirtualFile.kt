package io.github.natank25.issues.detail

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.impl.EditorTabTitleProvider
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import java.util.concurrent.ConcurrentHashMap

/** The editor-tab "file" of one issue. Get instances from [IssueFiles] so each issue has a single tab. */
class IssueVirtualFile internal constructor(val repo: RepoCoordinates, val number: Int) :
    LightVirtualFile("Issue #$number", PlainTextFileType.INSTANCE, "") {

    /** The last loaded state of the issue, for the tab title; null until the issue view has loaded it. */
    @Volatile
    var issue: Issue? = null

    init {
        isWritable = false
    }

    val tabTitle: String
        get() = issue?.let { "#$number ${it.title.take(MAX_TITLE)}${if (it.title.length > MAX_TITLE) "…" else ""}" } ?: "#$number"

    private companion object {
        const val MAX_TITLE = 40
    }
}

@Service(Service.Level.PROJECT)
class IssueFiles {
    private val files = ConcurrentHashMap<Pair<RepoCoordinates, Int>, IssueVirtualFile>()

    fun get(repo: RepoCoordinates, number: Int): IssueVirtualFile =
        files.computeIfAbsent(repo to number) { IssueVirtualFile(repo, number) }
}

object IssueEditorOpener {
    /** Opens the issue's tab, or focuses it if already open. Call on the EDT. */
    fun open(project: Project, repo: RepoCoordinates, number: Int, focus: Boolean = true) {
        OpenFileDescriptor(project, project.service<IssueFiles>().get(repo, number)).navigate(focus)
    }
}

class IssueTabTitleProvider : EditorTabTitleProvider, DumbAware {
    override fun getEditorTabTitle(project: Project, file: VirtualFile): String? = (file as? IssueVirtualFile)?.tabTitle

}
