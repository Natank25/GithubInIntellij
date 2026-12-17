package io.github.natank25.api.model

import java.time.Instant

enum class PullRequestState { OPEN, CLOSED, MERGED }

/** GitHub's summary of the reviews a pull request needs and got; null when the branch needs no review. */
enum class ReviewDecision { APPROVED, CHANGES_REQUESTED, REVIEW_REQUIRED }

/** Combined state of the head commit's checks and statuses. */
enum class ChecksState {
    SUCCESS, FAILURE, PENDING;

    companion object {
        /** GitHub's `StatusState`: ERROR counts as a failure, EXPECTED (a required check not reported) as pending. */
        fun fromStatusState(value: String?): ChecksState? = when (value) {
            "SUCCESS" -> SUCCESS
            "FAILURE", "ERROR" -> FAILURE
            "PENDING", "EXPECTED" -> PENDING
            else -> null
        }
    }
}

data class PullRequest(
    val id: String,
    val number: Int,
    val title: String,
    val state: PullRequestState,
    val isDraft: Boolean,
    val url: String,
    /** Null when the author's account was deleted ("ghost"). */
    val author: Actor?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val closedAt: Instant?,
    val mergedAt: Instant?,
    val baseRefName: String,
    val headRefName: String,
    /** The fork owner's login when the head branch lives in another repository, else null. */
    val headOwner: String?,
    val labels: List<Label>,
    val assignees: List<Actor>,
    val milestone: Milestone?,
    val commentCount: Int,
    val reviewDecision: ReviewDecision?,
    /** Null when the head commit has no checks or statuses. */
    val checks: ChecksState?,
) {
    /** The head branch as GitHub shows it: `owner:branch` for forks. */
    val headLabel: String get() = headOwner?.let { "$it:$headRefName" } ?: headRefName
}

enum class ReviewState { APPROVED, CHANGES_REQUESTED, COMMENTED, DISMISSED, PENDING }

/** Whether GitHub can merge the branch; UNKNOWN while it is still computing that. */
enum class Mergeable { MERGEABLE, CONFLICTING, UNKNOWN }

/** One check run or commit status of the head commit. */
data class Check(
    val name: String,
    /** The workflow, app or status description shown next to the name. */
    val description: String?,
    val state: CheckState,
    val url: String?,
)

enum class CheckState { SUCCESS, FAILURE, PENDING, NEUTRAL }

/** Where one reviewer stands: asked and not yet answered, or their latest approving / blocking review. */
data class Reviewer(val name: String, val avatarUrl: String?, val state: ReviewerState)

enum class ReviewerState { REQUESTED, APPROVED, CHANGES_REQUESTED, COMMENTED }

/** An issue the pull request will close when merged. */
data class ClosingIssue(val number: Int, val title: String, val url: String, val repository: String, val isOpen: Boolean)

/** A pull request with its description, merge state, checks, reviewers and full history, for its tab. */
data class PullRequestDetail(
    val pullRequest: PullRequest,
    val body: String,
    val bodyLastEditedAt: Instant?,
    val viewerCanUpdate: Boolean,
    /** GitHub does not let authors approve or request changes on their own pull request. */
    val viewerIsAuthor: Boolean,
    val headRefOid: String,
    /** The base branch's current commit; the diff starts at its merge base with [headRefOid]. */
    val baseRefOid: String,
    val commitCount: Int,
    val mergeable: Mergeable,
    /** GitHub's `MergeStateStatus` (CLEAN, BLOCKED, BEHIND, DIRTY, UNSTABLE, HAS_HOOKS, DRAFT, UNKNOWN), as sent. */
    val mergeStateStatus: String?,
    val reviewers: List<Reviewer>,
    val closingIssues: List<ClosingIssue>,
    val checks: List<Check>,
    /** Oldest first. */
    val timeline: List<TimelineItem>,
)

/** Which side of a diff a review thread is on: the base (LEFT, removed lines) or the head (RIGHT). */
enum class DiffSide { LEFT, RIGHT }

/** A conversation on lines of a pull request's diff. */
data class ReviewThread(
    val id: String,
    val path: String,
    /** The 1-based line it is attached to (the last of a range) on [side]; null once outdated. */
    val line: Int?,
    /** The first line of a multi-line comment, else null. */
    val startLine: Int?,
    val side: DiffSide,
    val isResolved: Boolean,
    val isOutdated: Boolean,
    val viewerCanResolve: Boolean,
    val viewerCanUnresolve: Boolean,
    val viewerCanReply: Boolean,
    /** Oldest first. */
    val comments: List<IssueComment>,
    /** Comments of the viewer's pending review, which only the viewer sees until it is submitted. */
    val pendingCommentIds: Set<String> = emptySet(),
    /** Where the thread was made, in the diff of the commit it was made on: kept for outdated threads. */
    val originalLine: Int? = null,
    val originalStartLine: Int? = null,
    /** The diff around the commented lines when the thread was made, as git prints it (starts with `@@`). */
    val diffHunk: String? = null,
) {
    /** A thread started in the viewer's pending review. */
    val isPending: Boolean get() = comments.firstOrNull()?.id in pendingCommentIds
}

/** The viewer's review that is not submitted yet; comments added in the diff go into it. */
data class PendingReview(val id: String, val commentCount: Int)

/** A new comment on lines of a file: [line] (1-based, the last of the range) on [side], from [startLine] when several. */
data class NewReviewComment(
    val path: String,
    val line: Int,
    val side: DiffSide,
    val startLine: Int?,
    val startSide: DiffSide?,
    val body: String,
)
