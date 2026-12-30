package io.github.natank25.notifications

import io.github.natank25.api.model.GitHubNotification
import java.time.Instant

/**
 * Which unread notifications are new since the last read, for popups. The first read of an inbox (and the first
 * after [reset]) only remembers what is there: what was unread before isn't news. A thread is new again when it
 * is unread with activity newer than last seen (a push or a comment on a thread already read); it then comes back
 * as an update, so the popup says so instead of repeating the first one. Threads are remembered after they leave
 * the inbox (read elsewhere), up to [MAX_REMEMBERED]. No Swing.
 */
class NewNotifications {
    /** A thread to pop up; [update]: seen before, this is new activity on it. */
    data class Fresh(val notification: GitHubNotification, val update: Boolean)

    private var seen: LinkedHashMap<String, Instant>? = null

    fun reset() {
        seen = null
    }

    /** The unread threads of [threads] that are new since the previous call, oldest first. */
    fun update(threads: List<GitHubNotification>): List<Fresh> {
        val previous = seen
        val next = object : LinkedHashMap<String, Instant>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Instant>?) = size > MAX_REMEMBERED
        }
        // Threads no longer listed stay remembered (oldest first), so their next activity is an update.
        val listed = threads.mapTo(HashSet()) { it.id }
        previous?.forEach { (id, at) -> if (id !in listed) next[id] = at }
        threads.forEach { next[it.id] = maxOf(it.updatedAt, previous?.get(it.id) ?: Instant.MIN) }
        seen = next
        if (previous == null) return emptyList()
        return threads.filter { it.unread && previous[it.id].let { last -> last == null || it.updatedAt > last } }
            .sortedBy { it.updatedAt }
            .map { Fresh(it, update = it.id in previous) }
    }

    companion object {
        const val MAX_REMEMBERED = 2000

        /** The reasons that ask something of the user: a review, a mention, an assignment, an approval. */
        val DIRECT_REASONS = setOf("review_requested", "mention", "team_mention", "assign", "approval_requested")

        fun wanted(notification: GitHubNotification, onlyDirect: Boolean) = !onlyDirect || notification.reason in DIRECT_REASONS
    }
}
