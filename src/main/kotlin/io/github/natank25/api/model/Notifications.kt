package io.github.natank25.api.model

import java.time.Instant

/** What a notification is about; the API's `subject.type`. */
enum class NotificationSubject { ISSUE, PULL_REQUEST, RELEASE, DISCUSSION, COMMIT, CHECK_SUITE, OTHER }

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
)

/**
 * One read of the inbox. [threads] is null when nothing changed since `If-Modified-Since` (then [lastModified]
 * stays the one sent). [pollInterval] is how many seconds GitHub asks clients to wait between reads.
 */
data class NotificationsPage(val threads: List<GitHubNotification>?, val lastModified: String?, val pollInterval: Int?)
