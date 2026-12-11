package io.github.natank25.pullrequests.detail

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.pullrequests.PullRequestsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens `#N` of a repository in the right tab: GitHub numbers issues and pull requests in one sequence. */
object NumberLinks {
    fun open(
        project: Project,
        scope: CoroutineScope,
        repo: RepoCoordinates,
        number: Int,
        openOnGitHubIfTypeUnknown: Boolean = true,
    ) {
        scope.launch {
            val isPullRequest = try {
                project.service<PullRequestsRepository>().isPullRequest(repo, number)
            } catch (_: GitHubApiException) {
                null
            }
            withContext(Dispatchers.EDT) {
                when (isPullRequest) {
                    true -> PullRequestEditorOpener.open(project, repo, number)
                    false -> IssueEditorOpener.open(project, repo, number)
                    null -> if (openOnGitHubIfTypeUnknown) {
                        BrowserUtil.browse(repo.server.webUrl.trimEnd('/') + "/${repo.fullName}/issues/$number")
                    } else {
                        IssueEditorOpener.open(project, repo, number)
                    }
                }
            }
        }
    }
}
