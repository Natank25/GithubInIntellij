package io.github.natank25.pullrequests

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.PullRequestsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Page
import io.github.natank25.api.model.PullRequest
import io.github.natank25.auth.GitHubAuthService
import java.util.concurrent.ConcurrentHashMap

/**
 * The single entry point for pull request reads and writes; publishes [PullRequestsChangedListener.TOPIC] after
 * every change it makes. Repository metadata (labels, users, milestones) comes from `IssuesRepository`, which
 * caches it for both.
 */
@Service(Service.Level.PROJECT)
class PullRequestsRepository(private val project: Project) {
    private val apis = ConcurrentHashMap<GitHubServer, PullRequestsApi>()

    /** [query] is GitHub search syntax, including the `repo:` and `is:pr` qualifiers. */
    suspend fun searchPullRequests(repo: RepoCoordinates, query: String, after: String? = null): Page<PullRequest> =
        api(repo.server).searchPullRequests(query, after = after)

    /** Tells open views to reload, e.g. after "Refresh". */
    fun notifyChanged(repo: RepoCoordinates, number: Int? = null) {
        project.messageBus.syncPublisher(PullRequestsChangedListener.TOPIC).pullRequestsChanged(repo, number)
    }

    private fun api(server: GitHubServer): PullRequestsApi = apis.computeIfAbsent(server) {
        PullRequestsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }
}
