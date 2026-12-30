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
)

/**
 * One read of the inbox. [threads] is null when nothing changed since `If-Modified-Since` (then [lastModified]
 * stays the one sent). [pollInterval] is how many seconds GitHub asks clients to wait between reads.
 */
data class NotificationsPage(val threads: List<GitHubNotification>?, val lastModified: String?, val pollInterval: Int?)
