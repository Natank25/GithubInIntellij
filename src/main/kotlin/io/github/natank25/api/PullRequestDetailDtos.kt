package io.github.natank25.api

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.ClosingIssue
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.HeadRepository
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.RepositoryMergeSettings
import io.github.natank25.api.model.Team
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.api.model.Reviewer
import io.github.natank25.api.model.ReviewerState
import io.github.natank25.api.model.ReviewState
import io.github.natank25.api.model.TimelineItem
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** The pull request node of `pullRequestDetail.graphql`, as raw JSON so [PullRequestDto] and the rest decode from it. */
@Serializable
internal data class PullRequestDetailRepo(val pullRequest: JsonObject? = null)

@Serializable
internal data class PullRequestBodyDto(
    val body: String = "",
    @Serializable(InstantSerializer::class) val lastEditedAt: Instant? = null,
    val viewerCanUpdate: Boolean = false,
    val viewerDidAuthor: Boolean = false,
    val headRefOid: String,
    val baseRefOid: String = "",
    val mergeable: String? = null,
    val mergeStateStatus: String? = null,
    val headRef: IdDto? = null,
    val headRepository: HeadRepositoryDto? = null,
    val baseRepository: BaseRepositoryDto? = null,
    val commitCount: CountDto = CountDto(0),
    val reviewRequests: ConnectionDto<ReviewRequestDto> = ConnectionDto(),
    val latestOpinionatedReviews: ConnectionDto<OpinionDto> = ConnectionDto(),
    val closingIssuesReferences: ConnectionDto<ClosingIssueDto> = ConnectionDto(),
    val checks: ConnectionDto<ChecksCommitNodeDto> = ConnectionDto(),
    val timelineItems: ConnectionDto<JsonObject> = ConnectionDto(),
) {
    fun mergeableModel(): Mergeable = Mergeable.entries.firstOrNull { it.name == mergeable } ?: Mergeable.UNKNOWN

    /** Pending requests first, then everyone whose latest review approved or blocked; one entry per person. */
    fun reviewers(): List<Reviewer> {
        val requested = reviewRequests.nodes.mapNotNull { it.requestedReviewer?.toReviewer(ReviewerState.REQUESTED) }
        val reviewed = latestOpinionatedReviews.nodes.mapNotNull { review ->
            val author = review.author ?: return@mapNotNull null
            val state = when (review.state) {
                "APPROVED" -> ReviewerState.APPROVED
                "CHANGES_REQUESTED" -> ReviewerState.CHANGES_REQUESTED
                "COMMENTED" -> ReviewerState.COMMENTED
                else -> return@mapNotNull null
            }
            Reviewer(author.login, author.avatarUrl, state, id = author.id)
        }
        // A re-requested reviewer appears in both; the pending request is what matters now.
        return requested + reviewed.filter { r -> requested.none { it.name == r.name } }
    }

    fun checksModel(): List<Check> =
        checks.nodes.lastOrNull()?.commit?.statusCheckRollup?.contexts?.nodes.orEmpty().mapNotNull(::parseCheck)
}

@Serializable
internal data class ReviewRequestDto(val requestedReviewer: JsonObject? = null)

private fun JsonObject.toReviewer(state: ReviewerState): Reviewer? {
    val name = (this["login"] ?: this["name"]) as? JsonPrimitive ?: return null
    return Reviewer(name.content, (this["avatarUrl"] as? JsonPrimitive)?.contentOrNull, state,
        id = (this["id"] as? JsonPrimitive)?.contentOrNull, isTeam = typename() == "Team")
}

@Serializable
internal data class IdDto(val id: String)

@Serializable
internal data class HeadRepositoryDto(val nameWithOwner: String, val url: String, val sshUrl: String) {
    fun toModel() = HeadRepository(nameWithOwner, url, sshUrl)
}

@Serializable
internal data class BaseRepositoryDto(
    val viewerPermission: String? = null,
    val mergeCommitAllowed: Boolean = false,
    val squashMergeAllowed: Boolean = false,
    val rebaseMergeAllowed: Boolean = false,
    val viewerDefaultMergeMethod: String? = null,
    val deleteBranchOnMerge: Boolean = false,
) {
    fun toModel() = RepositoryMergeSettings(
        allowedMergeMethods = buildSet {
            if (mergeCommitAllowed) add(MergeMethod.MERGE)
            if (squashMergeAllowed) add(MergeMethod.SQUASH)
            if (rebaseMergeAllowed) add(MergeMethod.REBASE)
        },
        defaultMergeMethod = MergeMethod.entries.firstOrNull { it.name == viewerDefaultMergeMethod },
        deleteBranchOnMerge = deleteBranchOnMerge,
        viewerPermission = viewerPermission,
    )
}

@Serializable
internal data class TeamsOrganization(val teams: ConnectionDto<TeamDto>)

@Serializable
internal data class TeamsData(val organization: TeamsOrganization? = null)

@Serializable
internal data class TeamDto(val id: String, val name: String, val slug: String) {
    fun toModel() = Team(id, name, slug)
}

@Serializable
internal data class OpinionDto(val state: String, val author: ActorDto? = null)

@Serializable
internal data class ClosingIssueDto(val number: Int, val title: String, val url: String, val state: String, val repository: RepoNameDto) {
    fun toModel() = ClosingIssue(number, title, url, repository.nameWithOwner, isOpen = state == "OPEN")
}

@Serializable
internal data class ChecksCommitNodeDto(val commit: ChecksCommitDto? = null)

@Serializable
internal data class ChecksCommitDto(val statusCheckRollup: ChecksRollupDto? = null)

@Serializable
internal data class ChecksRollupDto(val contexts: ConnectionDto<JsonObject> = ConnectionDto())

@Serializable
private data class CheckRunDto(
    val name: String,
    val status: String,
    val conclusion: String? = null,
    val detailsUrl: String? = null,
    val checkSuite: CheckSuiteDto? = null,
)

@Serializable
private data class CheckSuiteDto(val app: NameDto? = null, val workflowRun: WorkflowRunDto? = null)

@Serializable
private data class WorkflowRunDto(val workflow: NameDto)

@Serializable
private data class StatusContextDto(val context: String, val state: String, val description: String? = null, val targetUrl: String? = null)

/** A `CheckRun` or `StatusContext`; null for anything else. */
internal fun parseCheck(node: JsonObject): Check? = when (node.typename()) {
    "CheckRun" -> GitHubJson.decodeFromJsonElement(CheckRunDto.serializer(), node).let { run ->
        Check(
            name = run.name,
            description = run.checkSuite?.workflowRun?.workflow?.name ?: run.checkSuite?.app?.name,
            state = checkRunState(run.status, run.conclusion),
            url = run.detailsUrl,
        )
    }
    "StatusContext" -> GitHubJson.decodeFromJsonElement(StatusContextDto.serializer(), node).let { status ->
        Check(status.context, status.description, statusState(status.state), status.targetUrl)
    }
    else -> null
}

/** `CheckStatusState` + `CheckConclusionState`: anything not completed is pending. */
internal fun checkRunState(status: String, conclusion: String?): CheckState = when {
    status != "COMPLETED" -> CheckState.PENDING
    conclusion == "SUCCESS" -> CheckState.SUCCESS
    conclusion in setOf("FAILURE", "TIMED_OUT", "CANCELLED", "ACTION_REQUIRED", "STARTUP_FAILURE") -> CheckState.FAILURE
    else -> CheckState.NEUTRAL // NEUTRAL, SKIPPED, STALE
}

/** `StatusState` of a commit status. */
internal fun statusState(state: String): CheckState = when (state) {
    "SUCCESS" -> CheckState.SUCCESS
    "FAILURE", "ERROR" -> CheckState.FAILURE
    else -> CheckState.PENDING // PENDING, EXPECTED
}

@Serializable
private data class ReviewNodeDto(
    val id: String,
    val url: String,
    val state: String,
    val body: String = "",
    @Serializable(InstantSerializer::class) val submittedAt: Instant? = null,
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val author: ActorDto? = null,
    val comments: CountDto = CountDto(0),
)

@Serializable
private data class CommitNodeDto(val commit: CommitDetailDto)

@Serializable
private data class CommitDetailDto(
    val oid: String,
    val abbreviatedOid: String,
    val messageHeadline: String,
    @Serializable(InstantSerializer::class) val committedDate: Instant,
    val author: GitActorDto? = null,
)

@Serializable
private data class GitActorDto(val name: String? = null, val user: ActorDto? = null)

@Serializable
private data class OidDto(val abbreviatedOid: String)

@Serializable
private data class ForcePushDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val beforeCommit: OidDto? = null,
    val afterCommit: OidDto? = null,
)

@Serializable
private data class MergedEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val commit: OidDto? = null,
    val mergeRefName: String,
)

@Serializable
private data class ReviewRequestEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val requestedReviewer: JsonObject? = null,
)

@Serializable
private data class ActorEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
)

@Serializable
private data class HeadRefDeletedDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val headRefName: String,
)

@Serializable
private data class BaseRefChangedDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val previousRefName: String,
    val currentRefName: String,
)

/** The pull-request-only timeline types; null for anything else. */
internal fun parsePullRequestEvent(node: JsonObject): TimelineItem? {
    fun <T> decode(serializer: KSerializer<T>): T = GitHubJson.decodeFromJsonElement(serializer, node)
    fun ActorDto?.model(): Actor? = this?.toModel()

    return when (node.typename()) {
        "PullRequestReview" -> decode(ReviewNodeDto.serializer()).let {
            val state = ReviewState.entries.firstOrNull { s -> s.name == it.state } ?: ReviewState.COMMENTED
            // Pending reviews are the viewer's unsent drafts; they are not part of the history.
            if (state == ReviewState.PENDING) return null
            TimelineItem.Review(it.id, it.url, it.author.model(), it.submittedAt ?: it.createdAt, state, it.body, it.comments.totalCount)
        }
        "PullRequestCommit" -> decode(CommitNodeDto.serializer()).commit.let {
            TimelineItem.Commit(it.author?.user.model(), it.committedDate, it.oid, it.abbreviatedOid, it.messageHeadline, it.author?.name)
        }
        "HeadRefForcePushedEvent" -> decode(ForcePushDto.serializer()).let {
            TimelineItem.ForcePushed(it.actor.model(), it.createdAt, it.beforeCommit?.abbreviatedOid, it.afterCommit?.abbreviatedOid)
        }
        "MergedEvent" -> decode(MergedEventDto.serializer()).let {
            TimelineItem.Merged(it.actor.model(), it.createdAt, it.commit?.abbreviatedOid, it.mergeRefName)
        }
        "ReviewRequestedEvent", "ReviewRequestRemovedEvent" -> decode(ReviewRequestEventDto.serializer()).let {
            val reviewer = it.requestedReviewer?.let { r -> ((r["login"] ?: r["name"]) as? JsonPrimitive)?.contentOrNull }
            TimelineItem.ReviewRequested(it.actor.model(), it.createdAt, reviewer, added = node.typename() == "ReviewRequestedEvent")
        }
        "ReadyForReviewEvent", "ConvertToDraftEvent" -> decode(ActorEventDto.serializer()).let {
            TimelineItem.DraftChanged(it.actor.model(), it.createdAt, ready = node.typename() == "ReadyForReviewEvent")
        }
        "HeadRefDeletedEvent" -> decode(HeadRefDeletedDto.serializer()).let {
            TimelineItem.HeadRefDeleted(it.actor.model(), it.createdAt, it.headRefName)
        }
        "BaseRefChangedEvent" -> decode(BaseRefChangedDto.serializer()).let {
            TimelineItem.BaseRefChanged(it.actor.model(), it.createdAt, it.previousRefName, it.currentRefName)
        }
        else -> null
    }
}

@Serializable
internal data class ReviewThreadsRepo(val pullRequest: ReviewThreadsPr? = null)

@Serializable
internal data class ReviewThreadsPr(val reviewThreads: ConnectionDto<ReviewThreadDto> = ConnectionDto())

@Serializable
internal data class ReviewThreadDto(
    val id: String,
    val path: String,
    val line: Int? = null,
    val startLine: Int? = null,
    val originalLine: Int? = null,
    val originalStartLine: Int? = null,
    val diffSide: String = "RIGHT",
    val isResolved: Boolean = false,
    val isOutdated: Boolean = false,
    val viewerCanResolve: Boolean = false,
    val viewerCanUnresolve: Boolean = false,
    val viewerCanReply: Boolean = false,
    val comments: ConnectionDto<ReviewCommentDto> = ConnectionDto(),
) {
    fun toModel() = ReviewThread(
        id, path, line, startLine, if (diffSide == "LEFT") DiffSide.LEFT else DiffSide.RIGHT,
        isResolved, isOutdated, viewerCanResolve, viewerCanUnresolve, viewerCanReply, comments.nodes.map { it.toModel() },
        comments.nodes.filter { it.state == "PENDING" }.map { it.id }.toSet(),
        originalLine, originalStartLine, comments.nodes.firstOrNull()?.diffHunk,
    )
}

/** A review comment: an issue comment's fields plus its state (PENDING until its review is submitted). */
@Serializable
internal data class ReviewCommentDto(
    val id: String,
    val url: String,
    val body: String,
    val state: String? = null,
    val diffHunk: String? = null,
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    @Serializable(InstantSerializer::class) val lastEditedAt: Instant? = null,
    val viewerCanUpdate: Boolean = false,
    val viewerCanDelete: Boolean = false,
    val author: ActorDto? = null,
) {
    fun toModel() = IssueComment(id, url, author?.toModel(), body, createdAt, lastEditedAt, viewerCanUpdate, viewerCanDelete)
}

@Serializable
internal data class PullRequestFilesRepo(val pullRequest: PullRequestFilesPr? = null)

@Serializable
internal data class PullRequestFilesPr(val files: ConnectionDto<PullRequestFileDto> = ConnectionDto())

@Serializable
internal data class PullRequestFileDto(val path: String, val viewerViewedState: String? = null)

@Serializable
internal data class PendingReviewRepo(val pullRequest: PendingReviewPr? = null)

@Serializable
internal data class PendingReviewPr(val reviews: ConnectionDto<PendingReviewDto> = ConnectionDto())

@Serializable
internal data class PendingReviewDto(val id: String, val viewerDidAuthor: Boolean = false, val comments: CountDto = CountDto(0))

@Serializable
internal data class AddReviewData(val addPullRequestReview: ReviewPayloadDto? = null)

@Serializable
internal data class ReviewPayloadDto(val pullRequestReview: ReviewIdDto? = null)

@Serializable
internal data class ReviewIdDto(val id: String)
