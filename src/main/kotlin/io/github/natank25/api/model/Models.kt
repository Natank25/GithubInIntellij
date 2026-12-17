package io.github.natank25.api.model

import java.time.Instant

/** A GitHub user or bot. [id] is only loaded where it is needed (assignable users, for mutations). */
data class Actor(val login: String, val avatarUrl: String, val url: String, val id: String? = null)

data class Label(val id: String, val name: String, val color: String, val description: String?)

data class Milestone(val id: String, val number: Int, val title: String, val dueOn: Instant?)

enum class IssueState { OPEN, CLOSED }

enum class IssueStateReason { COMPLETED, NOT_PLANNED, REOPENED, DUPLICATE }

data class Issue(
    val id: String,
    val number: Int,
    val title: String,
    val state: IssueState,
    val stateReason: IssueStateReason?,
    val url: String,
    /** Null when the author's account was deleted ("ghost"). */
    val author: Actor?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val closedAt: Instant?,
    val labels: List<Label>,
    val assignees: List<Actor>,
    val milestone: Milestone?,
    val commentCount: Int,
)

data class IssueComment(
    val id: String,
    val url: String,
    val author: Actor?,
    val body: String,
    val createdAt: Instant,
    /** Set when the comment was edited after posting. */
    val lastEditedAt: Instant?,
    val viewerCanUpdate: Boolean,
    val viewerCanDelete: Boolean,
)

/** An issue with its description and full history, for the issue view. */
data class IssueDetail(
    val issue: Issue,
    val body: String,
    val bodyLastEditedAt: Instant?,
    val viewerCanUpdate: Boolean,
    /** Oldest first. */
    val timeline: List<TimelineItem>,
)

/** What happened on an issue after it was opened. [actor] is null for deleted accounts. */
sealed interface TimelineItem {
    val createdAt: Instant
    val actor: Actor?

    data class Comment(val comment: IssueComment) : TimelineItem {
        override val createdAt get() = comment.createdAt
        override val actor get() = comment.author
    }

    data class Labeled(override val actor: Actor?, override val createdAt: Instant, val label: Label, val added: Boolean) : TimelineItem

    data class Assigned(override val actor: Actor?, override val createdAt: Instant, val assignee: Actor?, val added: Boolean) : TimelineItem

    data class Closed(override val actor: Actor?, override val createdAt: Instant, val stateReason: IssueStateReason?) : TimelineItem

    data class Reopened(override val actor: Actor?, override val createdAt: Instant) : TimelineItem

    data class Renamed(override val actor: Actor?, override val createdAt: Instant, val from: String, val to: String) : TimelineItem

    data class Milestoned(override val actor: Actor?, override val createdAt: Instant, val milestoneTitle: String, val added: Boolean) : TimelineItem

    /** Another issue or pull request mentioned this one. */
    data class CrossReferenced(
        override val actor: Actor?,
        override val createdAt: Instant,
        val source: Reference,
        /** The referencing pull request will close this issue when merged. */
        val willClose: Boolean,
    ) : TimelineItem

    data class Reference(val repository: String, val number: Int, val title: String, val url: String, val isPullRequest: Boolean)

    // Pull request events. Issues never have them.

    /** A submitted review. [codeCommentCount] counts its comments on lines of code. */
    data class Review(
        val id: String,
        val url: String,
        override val actor: Actor?,
        override val createdAt: Instant,
        val state: ReviewState,
        val body: String,
        val codeCommentCount: Int,
    ) : TimelineItem

    /** A commit in the pull request; [actor] is its author's GitHub account, if any. */
    data class Commit(
        override val actor: Actor?,
        override val createdAt: Instant,
        val oid: String,
        val abbreviatedOid: String,
        val headline: String,
        /** The author's git name, for commits whose email matches no GitHub account. */
        val authorName: String?,
    ) : TimelineItem

    data class ForcePushed(override val actor: Actor?, override val createdAt: Instant, val before: String?, val after: String?) : TimelineItem

    data class Merged(override val actor: Actor?, override val createdAt: Instant, val commit: String?, val into: String) : TimelineItem

    /** A review was requested from, or no longer requested from, [reviewer] (a login or a team name). */
    data class ReviewRequested(override val actor: Actor?, override val createdAt: Instant, val reviewer: String?, val added: Boolean) : TimelineItem

    /** The pull request was marked ready for review ([ready]) or converted to a draft. */
    data class DraftChanged(override val actor: Actor?, override val createdAt: Instant, val ready: Boolean) : TimelineItem

    data class HeadRefDeleted(override val actor: Actor?, override val createdAt: Instant, val branch: String) : TimelineItem

    data class BaseRefChanged(override val actor: Actor?, override val createdAt: Instant, val from: String, val to: String) : TimelineItem
}

/** One page of a cursor-paged list. Pass [endCursor] as `after` to get the next page. */
data class Page<T>(val items: List<T>, val totalCount: Int?, val hasNextPage: Boolean, val endCursor: String?)

/** A new issue. IDs are GraphQL node IDs of the repository's labels, users and milestone. */
data class IssueDraft(
    val title: String,
    val body: String,
    val labelIds: List<String> = emptyList(),
    val assigneeIds: List<String> = emptyList(),
    val milestoneId: String? = null,
)

/** Changes to an issue; null fields stay as they are. Label and assignee lists replace the current ones. */
data class IssueChanges(
    val title: String? = null,
    val body: String? = null,
    val labelIds: List<String>? = null,
    val assigneeIds: List<String>? = null,
    val milestone: MilestoneChange? = null,
)

sealed interface MilestoneChange {
    data object Clear : MilestoneChange
    data class Set(val milestoneId: String) : MilestoneChange
}

/** Why an issue is closed; GitHub's `IssueClosedStateReason`. */
enum class CloseReason { COMPLETED, NOT_PLANNED }

/** A markdown issue template from the repository's `.github/ISSUE_TEMPLATE`. */
data class IssueTemplate(
    val name: String,
    val about: String?,
    val title: String?,
    val body: String?,
    val labelNames: List<String>,
    val assigneeLogins: List<String>,
)

/** An issue linked to another (parent, sub-issue, dependency), possibly in another repository. */
data class RelatedIssue(
    val id: String,
    val repo: io.github.natank25.api.RepoCoordinates,
    val number: Int,
    val title: String,
    val state: IssueState,
    val stateReason: IssueStateReason?,
    val url: String,
)

/**
 * An issue's sub-issues and dependencies. [subIssuesTotal] and [subIssuesCompleted] count every sub-issue, also those
 * past the first page in [subIssues]; [blockedByTotal] and [blockingTotal] likewise.
 */
data class IssueRelations(
    val issueId: String,
    val parent: RelatedIssue?,
    val subIssues: List<RelatedIssue>,
    val subIssuesTotal: Int,
    val subIssuesCompleted: Int,
    val blockedBy: List<RelatedIssue>,
    val blockedByTotal: Int,
    val blocking: List<RelatedIssue>,
    val blockingTotal: Int,
)

/** An issue with its parent, sub-issues (in GitHub's order) and dependencies, as the issue graph reads them. */
data class IssueWithRelations(
    val issue: RelatedIssue,
    val parent: RelatedIssue?,
    val subIssues: List<RelatedIssue>,
    val subIssuesTotal: Int,
    val subIssuesCompleted: Int,
    val blockedBy: List<RelatedIssue>,
    val blocking: List<RelatedIssue>,
)

/** A repository's issues with their relations, newest first; [truncated] when more issues exist than were read. */
data class IssuesWithRelations(val issues: List<IssueWithRelations>, val truncated: Boolean)
