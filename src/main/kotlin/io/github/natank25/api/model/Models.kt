package io.github.natank25.api.model

import java.time.Instant

data class Actor(val login: String, val avatarUrl: String, val url: String)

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
}

/** One page of a cursor-paged list. Pass [endCursor] as `after` to get the next page. */
data class Page<T>(val items: List<T>, val totalCount: Int?, val hasNextPage: Boolean, val endCursor: String?)
