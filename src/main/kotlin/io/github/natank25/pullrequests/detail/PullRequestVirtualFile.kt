package io.github.natank25.pullrequests.detail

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
import io.github.natank25.api.model.PullRequest
import java.util.concurrent.ConcurrentHashMap

/** The editor-tab "file" of one pull request. Get instances from [PullRequestFiles] so each has a single tab. */
class PullRequestVirtualFile internal constructor(val repo: RepoCoordinates, val number: Int) :
    LightVirtualFile("Pull Request #$number", PlainTextFileType.INSTANCE, "") {

    /** The last loaded state, for the tab title; null until the tab has loaded it. */
    @Volatile
    var pullRequest: PullRequest? = null

    init {
        isWritable = false
    }

    val tabTitle: String
        get() = pullRequest?.let { "#$number ${it.title.take(MAX_TITLE)}${if (it.title.length > MAX_TITLE) "…" else ""}" } ?: "#$number"

    private companion object {
        const val MAX_TITLE = 40
    }
}

@Service(Service.Level.PROJECT)
class PullRequestFiles {
    private val files = ConcurrentHashMap<Pair<RepoCoordinates, Int>, PullRequestVirtualFile>()

    fun get(repo: RepoCoordinates, number: Int): PullRequestVirtualFile =
        files.computeIfAbsent(repo to number) { PullRequestVirtualFile(repo, number) }
}

object PullRequestEditorOpener {
    /** Opens the pull request's tab, or focuses it if already open. Call on the EDT. */
    fun open(project: Project, repo: RepoCoordinates, number: Int, focus: Boolean = true) {
        OpenFileDescriptor(project, project.service<PullRequestFiles>().get(repo, number)).navigate(focus)
    }
}

class PullRequestTabTitleProvider : EditorTabTitleProvider, DumbAware {
    override fun getEditorTabTitle(project: Project, file: VirtualFile): String? = (file as? PullRequestVirtualFile)?.tabTitle
}
