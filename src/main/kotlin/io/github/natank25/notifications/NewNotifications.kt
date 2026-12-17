package io.github.natank25.notifications

import io.github.natank25.api.model.GitHubNotification
import java.time.Instant

/**
 * Which unread notifications are new since the last read, for popups. The first read of an inbox (and the first
 * after [reset]) only remembers what is there: what was unread before isn't news. A thread is new again when it
 * is unread with activity newer than last seen (a new comment on a thread already read). No Swing.
 */
class NewNotifications {
    private var seen: Map<String, Instant>? = null

    fun reset() {
        seen = null
    }

    /** The unread threads of [threads] that are new since the previous call, oldest first. */
    fun update(threads: List<GitHubNotification>): List<GitHubNotification> {
        val previous = seen
        seen = threads.associate { it.id to maxOf(it.updatedAt, previous?.get(it.id) ?: Instant.MIN) }
        if (previous == null) return emptyList()
        return threads.filter { it.unread && previous[it.id].let { last -> last == null || it.updatedAt > last } }.sortedBy { it.updatedAt }
    }

    companion object {
        /** The reasons that ask something of the user: a review, a mention, an assignment, an approval. */
        val DIRECT_REASONS = setOf("review_requested", "mention", "team_mention", "assign", "approval_requested")

        fun wanted(notification: GitHubNotification, onlyDirect: Boolean) = !onlyDirect || notification.reason in DIRECT_REASONS
    }
}
