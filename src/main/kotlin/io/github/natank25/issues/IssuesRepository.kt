package io.github.natank25.issues

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.IssuesApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Actor
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueDraft
import io.github.natank25.api.model.IssueTemplate
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.Page
import io.github.natank25.auth.GitHubAuthService
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

/**
 * The single entry point for issue reads and writes. Caches repository metadata (labels, assignable users,
 * milestones) briefly, and publishes [IssuesChangedListener.TOPIC] after every change it makes.
 */
@Service(Service.Level.PROJECT)
class IssuesRepository(private val project: Project) {
    private val apis = ConcurrentHashMap<GitHubServer, IssuesApi>()
    private val labels = TtlCache<RepoCoordinates, List<Label>>(METADATA_TTL)
    private val assignableUsers = TtlCache<RepoCoordinates, List<Actor>>(METADATA_TTL)
    private val milestones = TtlCache<RepoCoordinates, List<Milestone>>(METADATA_TTL)
    private val repositoryIds = TtlCache<RepoCoordinates, String>(kotlin.time.Duration.INFINITE)
    private val templates = TtlCache<RepoCoordinates, List<IssueTemplate>>(METADATA_TTL)

    /** [query] is GitHub search syntax, including the `repo:` and `is:issue` qualifiers. */
    suspend fun searchIssues(repo: RepoCoordinates, query: String, after: String? = null): Page<Issue> =
        api(repo.server).searchIssues(query, after = after)

    suspend fun labels(repo: RepoCoordinates): List<Label> = labels.getOrLoad(repo) { api(repo.server).labels(repo) }

    suspend fun assignableUsers(repo: RepoCoordinates): List<Actor> =
        assignableUsers.getOrLoad(repo) { api(repo.server).assignableUsers(repo) }

    suspend fun openMilestones(repo: RepoCoordinates): List<Milestone> =
        milestones.getOrLoad(repo) { api(repo.server).openMilestones(repo) }

    suspend fun issueDetail(repo: RepoCoordinates, number: Int): IssueDetail = api(repo.server).issueDetail(repo, number)

    suspend fun addComment(repo: RepoCoordinates, issue: Issue, body: String): IssueComment =
        api(repo.server).addComment(issue.id, body).also { notifyChanged(repo, issue.number) }

    suspend fun updateComment(repo: RepoCoordinates, issueNumber: Int, commentId: String, body: String): IssueComment =
        api(repo.server).updateComment(commentId, body).also { notifyChanged(repo, issueNumber) }

    suspend fun deleteComment(repo: RepoCoordinates, issueNumber: Int, commentId: String) {
        api(repo.server).deleteComment(commentId)
        notifyChanged(repo, issueNumber)
    }

    /** The repository's markdown issue templates; empty when GitHub cannot list them. */
    suspend fun issueTemplates(repo: RepoCoordinates): List<IssueTemplate> = templates.getOrLoad(repo) {
        try {
            api(repo.server).issueTemplates(repo)
        } catch (e: GitHubApiException) {
            if (e.error is GitHubApiError.GraphQL) emptyList() else throw e
        }
    }

    suspend fun createIssue(repo: RepoCoordinates, draft: IssueDraft): Issue {
        val repositoryId = repositoryIds.getOrLoad(repo) { api(repo.server).repositoryId(repo) }
        return api(repo.server).createIssue(repositoryId, draft).also { notifyChanged(repo, it.number) }
    }

    suspend fun updateIssue(repo: RepoCoordinates, issue: Issue, changes: IssueChanges): Issue =
        api(repo.server).updateIssue(issue.id, changes).also { notifyChanged(repo, issue.number) }

    suspend fun closeIssue(repo: RepoCoordinates, issue: Issue, reason: CloseReason): Issue =
        api(repo.server).closeIssue(issue.id, reason).also { notifyChanged(repo, issue.number) }

    suspend fun reopenIssue(repo: RepoCoordinates, issue: Issue): Issue =
        api(repo.server).reopenIssue(issue.id).also { notifyChanged(repo, issue.number) }

    /** Drops cached metadata so the next read goes to GitHub, and tells open views to refresh. */
    suspend fun refreshMetadata(repo: RepoCoordinates) {
        labels.invalidate(repo)
        assignableUsers.invalidate(repo)
        milestones.invalidate(repo)
        templates.invalidate(repo)
        notifyChanged(repo, null)
    }

    private fun notifyChanged(repo: RepoCoordinates, issueNumber: Int?) {
        project.messageBus.syncPublisher(IssuesChangedListener.TOPIC).issuesChanged(repo, issueNumber)
    }

    private fun api(server: GitHubServer): IssuesApi = apis.computeIfAbsent(server) {
        IssuesApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    private companion object {
        val METADATA_TTL = 5.minutes
    }
}
