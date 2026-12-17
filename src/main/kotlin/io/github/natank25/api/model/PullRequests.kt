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

/**
 * Where one reviewer stands: asked and not yet answered, or their latest approving / blocking review. [id] is the
 * user's or team's node ID (null if GitHub did not send it), [isTeam] tells a team from a user or bot.
 */
data class Reviewer(
    val name: String,
    val avatarUrl: String?,
    val state: ReviewerState,
    val id: String? = null,
    val isTeam: Boolean = false,
)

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
    /** The head branch's ref node ID, for "Delete branch"; null once the branch is deleted. */
    val headRefId: String? = null,
    /** Where the head branch lives; null when that repository was deleted. */
    val headRepository: HeadRepository? = null,
    val repositorySettings: RepositoryMergeSettings = RepositoryMergeSettings(),
)

/** The repository a pull request's head branch lives in: the base repository itself or a fork. */
data class HeadRepository(val nameWithOwner: String, val url: String, val sshUrl: String)

/** How GitHub can merge a pull request, as `PullRequestMergeMethod`. */
enum class MergeMethod { MERGE, SQUASH, REBASE }

/** The base repository's merge settings and what the viewer may do there. */
data class RepositoryMergeSettings(
    val allowedMergeMethods: Set<MergeMethod> = emptySet(),
    /** The method GitHub's merge button offers the viewer first. */
    val defaultMergeMethod: MergeMethod? = null,
    /** GitHub deletes the head branch itself after a merge. */
    val deleteBranchOnMerge: Boolean = false,
    /** `RepositoryPermission`: ADMIN, MAINTAIN, WRITE, TRIAGE or READ; null when unknown. */
    val viewerPermission: String? = null,
) {
    /** Merge, update and delete branches. */
    val viewerCanWrite: Boolean get() = viewerPermission in setOf("ADMIN", "MAINTAIN", "WRITE")

    /** Labels, assignees, milestone and reviewers. */
    val viewerCanTriage: Boolean get() = viewerCanWrite || viewerPermission == "TRIAGE"
}

/** A team of the repository's organization, which can be asked for a review. */
data class Team(val id: String, val name: String, val slug: String)

/** What "Merge" sends: [title] and [body] are the merge commit's (null for GitHub's default); rebase ignores both. */
data class MergeRequest(
    val method: MergeMethod,
    val title: String?,
    val body: String?,
    /** GitHub refuses the merge if the head moved since: someone pushed after the dialog opened. */
    val expectedHeadOid: String,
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

/** A pull request template of the repository (`.github/pull_request_template.md` and the other places GitHub reads). */
data class PullRequestTemplate(val filename: String, val body: String)

/** What "New Pull Request" needs from the repository, and who is signed in (the author, who can't review). */
data class PullRequestCreateInfo(
    val repositoryId: String,
    val defaultBranch: String?,
    val templates: List<PullRequestTemplate>,
    val viewerLogin: String? = null,
)

/**
 * A pull request to create. [headRefName] is the branch on GitHub, `owner:branch` when it lives in a fork; [baseRefName]
 * a branch of the repository it is created in.
 */
data class NewPullRequest(
    val repositoryId: String,
    val baseRefName: String,
    val headRefName: String,
    val title: String,
    val body: String,
    val draft: Boolean,
)

/** The pull request that brought a commit in, as blame shows it. [title] is null when only the commit's subject named it. */
data class CommitPullRequest(val number: Int, val title: String?, val state: PullRequestState?)

/** An open pull request next to another in a stack. */
data class StackedPullRequest(val number: Int, val title: String, val isDraft: Boolean)

/** The open pull requests [below] this one (it targets their head branch) and [above] it (they target its head). */
data class PullRequestStack(val below: List<StackedPullRequest>, val above: List<StackedPullRequest>) {
    val isEmpty: Boolean get() = below.isEmpty() && above.isEmpty()
}

/**
 * The base branch's merge queue: [enabled] when the branch uses one, then whether the pull request is in it, its
 * [position] (1 is next) and GitHub's `MergeQueueEntryState` (QUEUED, AWAITING_CHECKS, MERGEABLE, UNMERGEABLE, LOCKED).
 */
data class MergeQueueInfo(val enabled: Boolean, val inQueue: Boolean, val position: Int?, val state: String?)

/** What the pull request tab shows besides the pull request; each part is null when the server can't tell. */
data class PullRequestExtras(val stack: PullRequestStack?, val mergeQueue: MergeQueueInfo?)
