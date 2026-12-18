package io.github.natank25.pullrequests.blame

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.ex.EditorGutterComponentEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.openapi.vfs.VirtualFile
import git4idea.repo.GitRepositoryManager
import io.github.natank25.api.CommitPullRequestsApi
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.CommitPullRequest
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Fills the blame's "Pull Request" columns ([PullRequestBlameColumn]): at once from the commit subjects, then from
 * GitHub, which also knows the pull requests of commits merged without a subject naming them.
 */
@Service(Service.Level.PROJECT)
class BlamePullRequests(private val project: Project, private val scope: CoroutineScope) {
    private val loaders = ConcurrentHashMap<RepoCoordinates, CommitPullRequestsLoader>()
    private val columns: MutableMap<FileAnnotation, PullRequestBlameColumn> = Collections.synchronizedMap(WeakHashMap())

    /** The GitHub repository of [file]'s Git repository: the selected one when it is that, else the first. */
    fun repositoryFor(file: VirtualFile): RepoCoordinates? {
        val context = project.service<GitHubRepoContext>()
        val gitRepository = GitRepositoryManager.getInstance(project).getRepositoryForFileQuick(file) ?: return null
        val candidates = context.repositories.value.filter { context.gitRepositoryFor(it) == gitRepository }
        return context.selected.value?.takeIf { it in candidates } ?: candidates.firstOrNull()
    }

    /** The column for [annotation], or null when its file is in no GitHub repository. */
    fun createColumn(annotation: FileAnnotation): PullRequestBlameColumn? {
        val file = annotation.file ?: return null
        val repo = repositoryFor(file) ?: return null
        val column = PullRequestBlameColumn(project, annotation, repo)
        val provisional = annotation.revisions.orEmpty().mapNotNull { revision ->
            val number = revision.commitMessage?.let(CommitSubjects::pullRequestNumber) ?: return@mapNotNull null
            revision.revisionNumber.asString() to CommitPullRequest(number, null, null)
        }.toMap()
        column.pullRequests = provisional
        columns[annotation] = column
        val oids = (0..<annotation.lineCount).mapNotNullTo(LinkedHashSet()) { line ->
            annotation.getLineRevisionNumber(line)?.asString()?.takeIf { it.length == FULL_HASH && it.any { c -> c != '0' } }
        }
        if (oids.isEmpty()) return column
        scope.launch {
            val known = try {
                loader(repo).load(oids)
            } catch (e: GitHubApiException) {
                thisLogger().info("Pull requests of ${file.name}'s commits not read: ${e.error}")
                return@launch
            }
            column.pullRequests = PullRequestBlameColumn.merge(provisional, known)
            withContext(Dispatchers.EDT) { if (!annotation.isClosed) repaint(file) }
        }
        return column
    }

    /** The column made for [annotation], for its menu's action. */
    fun columnFor(annotation: FileAnnotation): PullRequestBlameColumn? = columns[annotation]

    private fun repaint(file: VirtualFile) {
        val document = FileDocumentManager.getInstance().getCachedDocument(file) ?: return
        EditorFactory.getInstance().getEditors(document, project).forEach { (it.gutter as? EditorGutterComponentEx)?.revalidateMarkup() }
    }

    private fun loader(repo: RepoCoordinates) = loaders.computeIfAbsent(repo) {
        val api = CommitPullRequestsApi(GitHubGraphQLClient(repo.server, token = { project.service<GitHubAuthService>().token(repo.server) }))
        CommitPullRequestsLoader(CommitPullRequestsSource { oids -> api.pullRequests(repo, oids) })
    }

    companion object {
        private const val FULL_HASH = 40
    }
}
