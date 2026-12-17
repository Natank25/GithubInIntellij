package io.github.natank25.api

import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.MergeRequest
import io.github.natank25.api.model.NewPullRequest
import io.github.natank25.api.model.PullRequestCreateInfo
import io.github.natank25.api.model.PullRequestTemplate
import io.github.natank25.api.model.RepositoryMergeSettings
import io.github.natank25.api.model.Team
import io.github.natank25.api.model.NewReviewComment
import io.github.natank25.api.model.Page
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.ReviewThread
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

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
            headRefId = body.headRef?.id,
            headRepository = body.headRepository?.toModel(),
            repositorySettings = body.baseRepository?.toModel() ?: RepositoryMergeSettings(),
        )
    }

    /** One pull request's list fields, e.g. for the status bar. */
    suspend fun pullRequest(repo: RepoCoordinates, number: Int): PullRequest =
        client.query("pullRequests/pullRequestSummary", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("number", number)
        }, RepositoryData.serializer(PullRequestSummaryRepo.serializer())).repository?.pullRequest?.toModel()
            ?: throw GitHubApiException(GitHubApiError.NotFound("Pull request #$number not found in ${repo.fullName}"))

    suspend fun createInfo(repo: RepoCoordinates): PullRequestCreateInfo {
        val data = client.query("repository/pullRequestCreateInfo", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
        }, CreateInfoData.serializer())
        val dto = data.repository ?: throw GitHubApiException(GitHubApiError.NotFound("Repository ${repo.fullName} not found"))
        return PullRequestCreateInfo(dto.id, dto.defaultBranchRef?.name,
            dto.pullRequestTemplates.orEmpty().map { PullRequestTemplate(it.filename, it.body.orEmpty()) }, data.viewer?.login)
    }

    suspend fun create(pr: NewPullRequest): PullRequest =
        client.query("pullRequests/createPullRequest", buildJsonObject {
            put("input", buildJsonObject {
                put("repositoryId", pr.repositoryId)
                put("baseRefName", pr.baseRefName)
                put("headRefName", pr.headRefName)
                put("title", pr.title)
                put("body", pr.body)
                put("draft", pr.draft)
            })
        }, CreatePullRequestData.serializer()).createPullRequest?.pullRequest?.toModel()
            ?: throw GitHubApiException(GitHubApiError.GraphQL(listOf("GitHub did not return the new pull request")))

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

    /**
     * Submits a review in one step: [event] is APPROVE, REQUEST_CHANGES or COMMENT. Fails while the viewer has a
     * pending review; submit that one with [submitPendingReview] instead.
     */
    suspend fun submitReview(pullRequestId: String, event: ReviewEvent, body: String) {
        addReview(pullRequestId, event = event, body = body.ifBlank { null })
    }

    /** Merges the pull request; fails if its head is no longer [MergeRequest.expectedHeadOid]. */
    suspend fun merge(pullRequestId: String, request: MergeRequest) {
        client.query("pullRequests/mergePullRequest", buildJsonObject { put("input", mergeInput(pullRequestId, request)) },
            JsonObject.serializer())
    }

    suspend fun setDraft(pullRequestId: String, draft: Boolean) {
        client.query(if (draft) "pullRequests/convertToDraft" else "pullRequests/markReadyForReview",
            buildJsonObject { put("pullRequestId", pullRequestId) }, JsonObject.serializer())
    }

    suspend fun setOpen(pullRequestId: String, open: Boolean) {
        client.query(if (open) "pullRequests/reopenPullRequest" else "pullRequests/closePullRequest",
            buildJsonObject { put("pullRequestId", pullRequestId) }, JsonObject.serializer())
    }

    /** Replaces the requested reviewers with these users and teams. */
    suspend fun requestReviews(pullRequestId: String, userIds: List<String>, teamIds: List<String>) {
        client.query("pullRequests/requestReviews", buildJsonObject {
            put("pullRequestId", pullRequestId)
            putJsonArray("userIds") { userIds.forEach(::add) }
            putJsonArray("teamIds") { teamIds.forEach(::add) }
        }, JsonObject.serializer())
    }

    /** Labels, assignees and milestone, as for issues; only the changed fields are sent. */
    suspend fun update(pullRequestId: String, changes: IssueChanges) {
        val issueInput = IssuesApi.updateInput(pullRequestId, changes)
        val input = buildJsonObject {
            put("pullRequestId", pullRequestId)
            issueInput.filterKeys { it != "id" }.forEach { (key, value) -> put(key, value) }
        }
        client.query("pullRequests/updatePullRequest", buildJsonObject { put("input", input) }, JsonObject.serializer())
    }

    /** Brings the base branch's new commits into the head branch, by a merge commit or a rebase. */
    suspend fun updateBranch(pullRequestId: String, expectedHeadOid: String, rebase: Boolean) {
        client.query("pullRequests/updateBranch", buildJsonObject {
            put("pullRequestId", pullRequestId)
            put("expectedHeadOid", expectedHeadOid)
            put("updateMethod", if (rebase) "REBASE" else "MERGE")
        }, JsonObject.serializer())
    }

    suspend fun deleteRef(refId: String) {
        client.query("pullRequests/deleteRef", buildJsonObject { put("refId", refId) }, JsonObject.serializer())
    }

    /** The teams of the organization [owner]; empty when [owner] is a user or the token cannot read them. */
    suspend fun teams(owner: String): List<Team> = try {
        IssuesApi.fetchAll { after ->
            client.query("repository/teams", buildJsonObject {
                put("owner", owner)
                put("after", after)
            }, TeamsData.serializer()).organization?.teams ?: ConnectionDto()
        }.map { it.toModel() }
    } catch (_: GitHubApiException) {
        emptyList()
    }

    /** The paths of the pull request's files the viewer marked as viewed. */
    suspend fun viewedFiles(repo: RepoCoordinates, number: Int): Set<String> =
        IssuesApi.fetchAll { after ->
            client.query("pullRequests/pullRequestFiles", buildJsonObject {
                put("owner", repo.owner)
                put("name", repo.name)
                put("number", number)
                put("after", after)
            }, RepositoryData.serializer(PullRequestFilesRepo.serializer())).repository?.pullRequest?.files
                ?: throw GitHubApiException(GitHubApiError.NotFound("Pull request #$number not found in ${repo.fullName}"))
        }.filter { it.viewerViewedState == "VIEWED" }.map { it.path }.toSet()

    suspend fun setFileViewed(pullRequestId: String, path: String, viewed: Boolean) {
        client.query(if (viewed) "pullRequests/markFileViewed" else "pullRequests/unmarkFileViewed", buildJsonObject {
            put("pullRequestId", pullRequestId)
            put("path", path)
        }, JsonObject.serializer())
    }

    /** The viewer's pending review of the pull request, or null. Only its author can see a pending review. */
    suspend fun pendingReview(repo: RepoCoordinates, number: Int): PendingReview? =
        client.query("pullRequests/pendingReview", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("number", number)
        }, RepositoryData.serializer(PendingReviewRepo.serializer())).repository?.pullRequest?.reviews?.nodes
            ?.firstOrNull { it.viewerDidAuthor }?.let { PendingReview(it.id, it.comments.totalCount) }

    /** Starts a pending review with [comment] as its first thread; returns the review's ID. */
    suspend fun startReview(pullRequestId: String, commitOid: String, comment: NewReviewComment): String =
        addReview(pullRequestId, commitOid = commitOid, threads = listOf(comment))

    /** Posts [comment] at once, as a review with only that comment. */
    suspend fun addSingleComment(pullRequestId: String, commitOid: String, comment: NewReviewComment) {
        addReview(pullRequestId, commitOid = commitOid, event = ReviewEvent.COMMENT, threads = listOf(comment))
    }

    /** Adds [comment] as a new thread of the pending review [reviewId]. */
    suspend fun addReviewThread(reviewId: String, comment: NewReviewComment) {
        client.query("pullRequests/addReviewThread", buildJsonObject {
            put("reviewId", reviewId)
            put("path", comment.path)
            put("line", comment.line)
            put("side", comment.side.name)
            put("startLine", comment.startLine)
            put("startSide", comment.startSide?.name)
            put("body", comment.body)
        }, JsonObject.serializer())
    }

    suspend fun submitPendingReview(reviewId: String, event: ReviewEvent, body: String) {
        client.query("pullRequests/submitPendingReview", buildJsonObject {
            put("reviewId", reviewId)
            put("event", event.name)
            put("body", body.ifBlank { null })
        }, JsonObject.serializer())
    }

    /** Discards the pending review [reviewId] with its comments. */
    suspend fun deleteReview(reviewId: String) {
        client.query("pullRequests/deleteReview", buildJsonObject { put("reviewId", reviewId) }, JsonObject.serializer())
    }

    private suspend fun addReview(
        pullRequestId: String,
        commitOid: String? = null,
        event: ReviewEvent? = null,
        body: String? = null,
        threads: List<NewReviewComment> = emptyList(),
    ): String = client.query("pullRequests/addReview", buildJsonObject {
        put("pullRequestId", pullRequestId)
        put("commitOID", commitOid)
        put("event", event?.name)
        put("body", body)
        put("threads", buildJsonArray {
            threads.forEach { comment ->
                add(buildJsonObject {
                    put("path", comment.path)
                    put("line", comment.line)
                    put("side", comment.side.name)
                    put("startLine", comment.startLine)
                    put("startSide", comment.startSide?.name)
                    put("body", comment.body)
                })
            }
        })
    }, AddReviewData.serializer()).addPullRequestReview?.pullRequestReview?.id
        ?: throw GitHubApiException(GitHubApiError.GraphQL(listOf("GitHub did not return the new review")))
}

/** `MergePullRequestInput`: GitHub's default title and message when [MergeRequest.title] / [MergeRequest.body] are null. */
internal fun mergeInput(pullRequestId: String, request: MergeRequest): JsonObject = buildJsonObject {
    put("pullRequestId", pullRequestId)
    put("mergeMethod", request.method.name)
    put("expectedHeadOid", request.expectedHeadOid)
    if (request.method != MergeMethod.REBASE) {
        request.title?.takeIf { it.isNotBlank() }?.let { put("commitHeadline", it) }
        request.body?.takeIf { it.isNotBlank() }?.let { put("commitBody", it) }
    }
}

/** What a submitted review says, as GitHub's `PullRequestReviewEvent`. */
enum class ReviewEvent { APPROVE, REQUEST_CHANGES, COMMENT }

@Serializable
internal data class CreateInfoRepo(
    val id: String,
    val defaultBranchRef: NameDto? = null,
    val pullRequestTemplates: List<PullRequestTemplateDto>? = null,
)

@Serializable
internal data class CreateInfoData(val viewer: LoginDto? = null, val repository: CreateInfoRepo? = null)

@Serializable
internal data class PullRequestTemplateDto(val filename: String, val body: String? = null)

@Serializable
internal data class CreatePullRequestPayload(val pullRequest: PullRequestDto? = null)

@Serializable
internal data class CreatePullRequestData(val createPullRequest: CreatePullRequestPayload? = null)

@Serializable
internal data class PullRequestSummaryRepo(val pullRequest: PullRequestDto? = null)

@Serializable
internal data class IssueOrPullRequestRepo(val issueOrPullRequest: JsonObject? = null)

