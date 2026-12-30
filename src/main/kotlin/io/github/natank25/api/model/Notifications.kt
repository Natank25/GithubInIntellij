package io.github.natank25.api.model

import java.time.Instant

/** What a notification is about; the API's `subject.type`. */
enum class NotificationSubject { ISSUE, PULL_REQUEST, RELEASE, DISCUSSION, COMMIT, CHECK_SUITE, SECURITY_ALERT, OTHER }

/** An issue's or pull request's state now, read apart from the notification (GitHub's notifications don't say). */
enum class SubjectState { OPEN, CLOSED, NOT_PLANNED, DRAFT, MERGED }

/**
 * A notification thread. [reason] is GitHub's (`mention`, `review_requested`, `assign`, ...); [repository] is
 * "owner/name"; [number] is the issue's or pull request's; [webUrl] is its page, or the repository's list for
 * kinds the API gives no page for.
 */
data class GitHubNotification(
    val id: String,
    val unread: Boolean,
    val reason: String,
    val updatedAt: Instant,
    val title: String,
    val subject: NotificationSubject,
    val repository: String,
    val number: Int?,
    val webUrl: String,
    /** A workflow run's result, from a CI notification's title ("Build workflow run failed for main branch"). */
    val runState: RunState? = null,
    /** When the user last read the thread; null if never (GitHub doesn't say for threads never opened). */
    val lastReadAt: Instant? = null,
)

/** What happened on an issue or pull request, as a notification shows it. */
enum class ThreadEventKind {
    MENTIONED, COMMENTED, APPROVED, CHANGES_REQUESTED, REVIEWED, COMMITS, FORCE_PUSHED, MERGED, CLOSED, REOPENED,
    ASSIGNED, REVIEW_REQUESTED, READY_FOR_REVIEW, CONVERTED_TO_DRAFT,
}

/**
 * One event of a thread's timeline. [actor] is a login; [reference] the issue or pull request that mentioned it
 * ([referenceRepository] when in another repository, [referenceTitle] its title); [target] who was assigned or asked
 * to review; [count] how many commits; [excerpt] the first line of a comment or review, when read with bodies.
 * Commits are placed by their commit date, which can be older than their push.
 */
data class ThreadEvent(
    val kind: ThreadEventKind,
    val at: Instant,
    val actor: String? = null,
    val reference: Int? = null,
    val referenceRepository: String? = null,
    val referenceTitle: String? = null,
    val target: String? = null,
    val count: Int = 1,
    val excerpt: String? = null,
)

/** An issue's or pull request's state and its last [events], newest first, of [totalEvents] in its timeline. */
data class SubjectInfo(val state: SubjectState?, val events: List<ThreadEvent> = emptyList(), val totalEvents: Int = events.size)

/** Subjects read by number, with the login of the user reading them ([viewer]). */
data class SubjectsRead(val viewer: String?, val subjects: Map<Int, SubjectInfo>)

/**
 * One read of the inbox. [threads] is null when nothing changed since `If-Modified-Since` (then [lastModified]
 * stays the one sent). [pollInterval] is how many seconds GitHub asks clients to wait between reads.
 */
data class NotificationsPage(val threads: List<GitHubNotification>?, val lastModified: String?, val pollInterval: Int?)
