package io.github.natank25.pullrequests

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.PullRequestsApi
import io.github.natank25.api.PullRequestExtrasApi
import io.github.natank25.api.model.MergeQueueInfo
import io.github.natank25.api.model.PullRequestStack
import io.github.natank25.api.model.Reviewer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.MergeRequest
import io.github.natank25.api.model.NewPullRequest
import io.github.natank25.api.model.PullRequestCreateInfo
import io.github.natank25.api.model.Team
import io.github.natank25.api.model.NewReviewComment
import io.github.natank25.api.model.Page
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.ReviewThread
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

    suspend fun pullRequestDetail(repo: RepoCoordinates, number: Int): PullRequestDetail =
        api(repo.server).pullRequestDetail(repo, number)

    suspend fun pullRequestSummary(repo: RepoCoordinates, number: Int): PullRequest = api(repo.server).pullRequest(repo, number)

    /** Whether #[number] is a pull request (true), an issue (false), or does not exist (null). */
    suspend fun isPullRequest(repo: RepoCoordinates, number: Int): Boolean? = api(repo.server).isPullRequest(repo, number)

    suspend fun addComment(repo: RepoCoordinates, pr: PullRequest, body: String): IssueComment =
        api(repo.server).addComment(pr.id, body).also { notifyChanged(repo, pr.number) }

    suspend fun updateComment(repo: RepoCoordinates, number: Int, commentId: String, body: String): IssueComment =
        api(repo.server).updateComment(commentId, body).also { notifyChanged(repo, number) }

    suspend fun deleteComment(repo: RepoCoordinates, number: Int, commentId: String) {
        api(repo.server).deleteComment(commentId)
        notifyChanged(repo, number)
    }

    /** Submits the viewer's pending review if there is one (with its comments), else a review without comments. */
    suspend fun submitReview(repo: RepoCoordinates, pr: PullRequest, event: ReviewEvent, body: String) {
        val api = api(repo.server)
        val pending = api.pendingReview(repo, pr.number)
        if (pending != null) api.submitPendingReview(pending.id, event, body) else api.submitReview(pr.id, event, body)
        notifyChanged(repo, pr.number)
    }

    suspend fun merge(repo: RepoCoordinates, pr: PullRequest, request: MergeRequest) {
        api(repo.server).merge(pr.id, request)
        notifyChanged(repo, pr.number)
    }

    /** Converts to a draft ([draft] true) or marks ready for review. */
    suspend fun setDraft(repo: RepoCoordinates, pr: PullRequest, draft: Boolean) {
        api(repo.server).setDraft(pr.id, draft)
        notifyChanged(repo, pr.number)
    }

    /** Reopens ([open] true) or closes without merging. */
    suspend fun setOpen(repo: RepoCoordinates, pr: PullRequest, open: Boolean) {
        api(repo.server).setOpen(pr.id, open)
        notifyChanged(repo, pr.number)
    }

    /** Replaces the pending review requests. */
    suspend fun requestReviews(repo: RepoCoordinates, pr: PullRequest, userIds: List<String>, teamIds: List<String>) {
        api(repo.server).requestReviews(pr.id, userIds, teamIds)
        notifyChanged(repo, pr.number)
    }

    suspend fun update(repo: RepoCoordinates, pr: PullRequest, changes: IssueChanges) {
        api(repo.server).update(pr.id, changes)
        notifyChanged(repo, pr.number)
    }

    suspend fun updateBranch(repo: RepoCoordinates, pr: PullRequest, expectedHeadOid: String, rebase: Boolean) {
        api(repo.server).updateBranch(pr.id, expectedHeadOid, rebase)
        notifyChanged(repo, pr.number)
    }

    /** Deletes the head branch on GitHub, given its ref ID from the pull request's detail. */
    suspend fun deleteBranch(repo: RepoCoordinates, number: Int, refId: String) {
        api(repo.server).deleteRef(refId)
        notifyChanged(repo, number)
    }

    suspend fun createInfo(repo: RepoCoordinates): PullRequestCreateInfo = api(repo.server).createInfo(repo)

    /**
     * Creates the pull request, then asks [reviewerIds] / [teamIds] for reviews and sets [changes] (labels, assignees,
     * milestone), which `createPullRequest` doesn't take. Returns the new pull request and the error of a step after
     * the creation, if one failed (the pull request exists then anyway).
     */
    suspend fun create(
        repo: RepoCoordinates,
        draft: NewPullRequest,
        reviewerIds: List<String>,
        teamIds: List<String>,
        changes: IssueChanges?,
    ): Pair<PullRequest, GitHubApiError?> {
        val api = api(repo.server)
        val pr = api.create(draft)
        val error = try {
            if (reviewerIds.isNotEmpty() || teamIds.isNotEmpty()) api.requestReviews(pr.id, reviewerIds, teamIds)
            if (changes != null) api.update(pr.id, changes)
            null
        } catch (e: GitHubApiException) {
            e.error
        }
        notifyChanged(repo)
        return pr to error
    }

    /** Teams that can be asked for reviews; empty for a user's repository. */
    suspend fun teams(repo: RepoCoordinates): List<Team> = api(repo.server).teams(repo.owner)

    suspend fun viewedFiles(repo: RepoCoordinates, number: Int): Set<String> = api(repo.server).viewedFiles(repo, number)

    suspend fun setFileViewed(repo: RepoCoordinates, pullRequestId: String, path: String, viewed: Boolean) =
        api(repo.server).setFileViewed(pullRequestId, path, viewed)

    suspend fun pendingReview(repo: RepoCoordinates, number: Int): PendingReview? = api(repo.server).pendingReview(repo, number)

    /** Discards the viewer's pending review [reviewId] with its comments. */
    suspend fun discardReview(repo: RepoCoordinates, number: Int, reviewId: String) {
        api(repo.server).deleteReview(reviewId)
        notifyChanged(repo, number)
    }

    suspend fun reviewThreads(repo: RepoCoordinates, number: Int): List<ReviewThread> = api(repo.server).reviewThreads(repo, number)

    /** Thread changes do not notify: [io.github.natank25.pullrequests.review.ReviewThreads] reloads after them. */
    suspend fun replyToThread(repo: RepoCoordinates, threadId: String, body: String) = api(repo.server).replyToThread(threadId, body)

    suspend fun setThreadResolved(repo: RepoCoordinates, threadId: String, resolved: Boolean) =
        api(repo.server).setThreadResolved(threadId, resolved)

    suspend fun updateReviewComment(repo: RepoCoordinates, commentId: String, body: String) =
        api(repo.server).updateReviewComment(commentId, body)

    suspend fun deleteReviewComment(repo: RepoCoordinates, commentId: String) = api(repo.server).deleteReviewComment(commentId)

    /** Starts the viewer's pending review on the head commit [commitOid] with [comment]; returns the review's ID. */
    suspend fun startReview(repo: RepoCoordinates, pullRequestId: String, commitOid: String, comment: NewReviewComment): String =
        api(repo.server).startReview(pullRequestId, commitOid, comment)

    suspend fun addReviewThread(repo: RepoCoordinates, reviewId: String, comment: NewReviewComment) =
        api(repo.server).addReviewThread(reviewId, comment)

    /** Posts [comment] at once, outside any review; the pull request's timeline shows it, so this notifies. */
    suspend fun addSingleComment(repo: RepoCoordinates, number: Int, pullRequestId: String, commitOid: String, comment: NewReviewComment) {
        api(repo.server).addSingleComment(pullRequestId, commitOid, comment)
        notifyChanged(repo, number)
    }

    /** Tells open views to reload, e.g. after "Refresh". */
    private val extraApis = ConcurrentHashMap<GitHubServer, PullRequestExtrasApi>()

    private fun extras(server: GitHubServer): PullRequestExtrasApi = extraApis.computeIfAbsent(server) {
        PullRequestExtrasApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    /** The open pull requests stacked under and over one going from [head] into [base]. */
    suspend fun stack(repo: RepoCoordinates, base: String, head: String): PullRequestStack = extras(repo.server).stack(repo, base, head)

    suspend fun mergeQueue(repo: RepoCoordinates, number: Int): MergeQueueInfo = extras(repo.server).mergeQueue(repo, number)

    suspend fun enqueue(repo: RepoCoordinates, pr: PullRequest, expectedHeadOid: String?) {
        extras(repo.server).enqueue(pr.id, expectedHeadOid)
        notifyChanged(repo, pr.number)
    }

    suspend fun dequeue(repo: RepoCoordinates, pr: PullRequest) {
        extras(repo.server).dequeue(pr.id)
        notifyChanged(repo, pr.number)
    }

    /** Asks a reviewer (a user or a team) again for a review, keeping the other requests. */
    suspend fun rerequestReview(repo: RepoCoordinates, pr: PullRequest, reviewer: Reviewer) {
        val id = reviewer.id ?: return
        extras(repo.server).rerequestReviews(pr.id, if (reviewer.isTeam) emptyList() else listOf(id), if (reviewer.isTeam) listOf(id) else emptyList())
        notifyChanged(repo, pr.number)
    }

    fun notifyChanged(repo: RepoCoordinates, number: Int? = null) {
        project.messageBus.syncPublisher(PullRequestsChangedListener.TOPIC).pullRequestsChanged(repo, number)
    }

    private fun api(server: GitHubServer): PullRequestsApi = apis.computeIfAbsent(server) {
        PullRequestsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }
}
