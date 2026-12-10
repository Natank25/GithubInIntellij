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
    val author: Actor?,
    val body: String,
    val createdAt: Instant,
    val updatedAt: Instant,
    val viewerCanUpdate: Boolean,
    val viewerCanDelete: Boolean,
)

/** One page of a cursor-paged list. Pass [endCursor] as `after` to get the next page. */
data class Page<T>(val items: List<T>, val totalCount: Int?, val hasNextPage: Boolean, val endCursor: String?)
