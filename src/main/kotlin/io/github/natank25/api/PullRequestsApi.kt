package io.github.natank25.api

import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.Page
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.ReviewThread
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pull request reads against one server. Stateless; caching lives in `PullRequestsRepository`. */
class PullRequestsApi(private val client: GitHubGraphQLClient) {

    /**
     * Runs a GitHub search for pull requests. [query] is GitHub search syntax and should contain `repo:` and
     * `is:pr`; issues in the results are dropped.
     */
    suspend fun searchPullRequests(query: String, first: Int = IssuesApi.DEFAULT_PAGE_SIZE, after: String? = null): Page<PullRequest> {
        val data = client.query("pullRequests/searchPullRequests", buildJsonObject {
            put("query", query)
            put("first", first)
            put("after", after)
        }, SearchData.serializer())
        val search = data.search
        // Search nodes are a union; anything that is not a PullRequest comes back as an empty object.
        val pullRequests = search.nodes
            .filter { it is JsonObject && "id" in it }
            .map { GitHubJson.decodeFromJsonElement(PullRequestDto.serializer(), it).toModel() }
        return Page(pullRequests, search.issueCount, search.pageInfo.hasNextPage, search.pageInfo.endCursor)
    }

    /** The pull request with its description, merge state, checks, reviewers and every timeline page. */
    suspend fun pullRequestDetail(repo: RepoCoordinates, number: Int): PullRequestDetail {
        var first: JsonObject? = null
        val nodes = IssuesApi.fetchAll { after ->
            val data = client.query("pullRequests/pullRequestDetail", buildJsonObject {
                put("owner", repo.owner)
                put("name", repo.name)
                put("number", number)
                put("after", after)
            }, RepositoryData.serializer(PullRequestDetailRepo.serializer()))
            val pr = data.repository?.pullRequest
                ?: throw GitHubApiException(GitHubApiError.NotFound("Pull request #$number not found in ${repo.fullName}"))
            if (first == null) first = pr
            GitHubJson.decodeFromJsonElement(PullRequestBodyDto.serializer(), pr).timelineItems
        }
        val json = first!!
        val body = GitHubJson.decodeFromJsonElement(PullRequestBodyDto.serializer(), json)
        return PullRequestDetail(
            pullRequest = GitHubJson.decodeFromJsonElement(PullRequestDto.serializer(), json).toModel(),
            body = body.body,
            bodyLastEditedAt = body.lastEditedAt,
            viewerCanUpdate = body.viewerCanUpdate,
            viewerIsAuthor = body.viewerDidAuthor,
            headRefOid = body.headRefOid,
            baseRefOid = body.baseRefOid,
            commitCount = body.commitCount.totalCount,
            mergeable = body.mergeableModel(),
            mergeStateStatus = body.mergeStateStatus,
            reviewers = body.reviewers(),
            closingIssues = body.closingIssuesReferences.nodes.map { it.toModel() },
            checks = body.checksModel(),
            timeline = nodes.mapNotNull(::parseTimelineItem),
        )
    }

    /** Whether #[number] is a pull request (true), an issue (false), or does not exist (null). */
    suspend fun isPullRequest(repo: RepoCoordinates, number: Int): Boolean? =
        client.query("repository/issueOrPullRequest", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("number", number)
        }, RepositoryData.serializer(IssueOrPullRequestRepo.serializer())).repository?.issueOrPullRequest?.typename()
            ?.let { it == "PullRequest" }

    /** Every review thread of the pull request, with its comments. */
    suspend fun reviewThreads(repo: RepoCoordinates, number: Int): List<ReviewThread> =
        IssuesApi.fetchAll { after ->
            client.query("pullRequests/reviewThreads", buildJsonObject {
                put("owner", repo.owner)
                put("name", repo.name)
                put("number", number)
                put("after", after)
            }, RepositoryData.serializer(ReviewThreadsRepo.serializer())).repository?.pullRequest?.reviewThreads
                ?: throw GitHubApiException(GitHubApiError.NotFound("Pull request #$number not found in ${repo.fullName}"))
        }.map { it.toModel() }

    suspend fun replyToThread(threadId: String, body: String) {
        client.query("pullRequests/replyToThread", buildJsonObject {
            put("threadId", threadId)
            put("body", body)
        }, JsonObject.serializer())
    }

    suspend fun setThreadResolved(threadId: String, resolved: Boolean) {
        client.query(if (resolved) "pullRequests/resolveThread" else "pullRequests/unresolveThread",
            buildJsonObject { put("threadId", threadId) }, JsonObject.serializer())
    }

    suspend fun updateReviewComment(commentId: String, body: String) {
        client.query("pullRequests/updateReviewComment", buildJsonObject {
            put("id", commentId)
            put("body", body)
        }, JsonObject.serializer())
    }

    suspend fun deleteReviewComment(commentId: String) {
        client.query("pullRequests/deleteReviewComment", buildJsonObject { put("id", commentId) }, JsonObject.serializer())
    }

    /** GitHub's comment mutations take a pull request's node ID like an issue's. */
    suspend fun addComment(pullRequestId: String, body: String): IssueComment =
        client.query("issues/addComment", buildJsonObject {
            put("subjectId", pullRequestId)
            put("body", body)
        }, AddCommentData.serializer()).addComment.commentEdge.node.toModel()

    suspend fun updateComment(commentId: String, body: String): IssueComment =
        client.query("issues/updateComment", buildJsonObject {
            put("id", commentId)
            put("body", body)
        }, UpdateCommentData.serializer()).updateIssueComment.issueComment.toModel()

    suspend fun deleteComment(commentId: String) {
        client.query("issues/deleteComment", buildJsonObject { put("id", commentId) }, DeleteCommentData.serializer())
    }

    /** Submits a review in one step: [event] is APPROVE, REQUEST_CHANGES or COMMENT. */
    suspend fun submitReview(pullRequestId: String, event: ReviewEvent, body: String) {
        client.query("pullRequests/submitReview", buildJsonObject {
            put("pullRequestId", pullRequestId)
            put("event", event.name)
            put("body", body.ifBlank { null })
        }, SubmitReviewData.serializer())
    }
}

/** What a submitted review says, as GitHub's `PullRequestReviewEvent`. */
enum class ReviewEvent { APPROVE, REQUEST_CHANGES, COMMENT }

@Serializable
internal data class IssueOrPullRequestRepo(val issueOrPullRequest: JsonObject? = null)

@Serializable
internal data class SubmitReviewData(val addPullRequestReview: JsonObject? = null)
