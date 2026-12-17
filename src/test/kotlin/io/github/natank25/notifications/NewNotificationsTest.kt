package io.github.natank25.notifications

import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class NewNotificationsTest {
    private fun thread(id: String, minute: Long, unread: Boolean = true, reason: String = "subscribed") = GitHubNotification(
        id, unread, reason, Instant.ofEpochSecond(minute * 60), "Title $id", NotificationSubject.ISSUE, "o/r", 1, "https://github.com/o/r/issues/1",
    )

    private fun ids(list: List<GitHubNotification>) = list.map { it.id }

    @Test
    fun `the first read is only remembered, then new unread threads and new activity pop up`() {
        val tracker = NewNotifications()
        assertEquals(emptyList<String>(), ids(tracker.update(listOf(thread("a", 1), thread("b", 2)))))
        assertEquals("same inbox", emptyList<String>(), ids(tracker.update(listOf(thread("a", 1), thread("b", 2)))))
        assertEquals("new ones, oldest first", listOf("d", "c"),
            ids(tracker.update(listOf(thread("c", 9), thread("d", 8), thread("a", 1), thread("e", 7, unread = false)))))
        assertEquals("read here: nothing", emptyList<String>(), ids(tracker.update(listOf(thread("a", 1, unread = false)))))
        assertEquals("new activity on a read thread", listOf("a"), ids(tracker.update(listOf(thread("a", 10)))))
    }

    @Test
    fun `after a reset the next read is only remembered`() {
        val tracker = NewNotifications()
        tracker.update(listOf(thread("a", 1)))
        tracker.reset()
        assertEquals(emptyList<String>(), ids(tracker.update(listOf(thread("x", 5), thread("y", 6)))))
        assertEquals(listOf("z"), ids(tracker.update(listOf(thread("x", 5), thread("z", 7)))))
    }

    @Test
    fun `only direct reasons when asked`() {
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "review_requested"), onlyDirect = true))
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "mention"), onlyDirect = true))
        assertFalse(NewNotifications.wanted(thread("a", 1, reason = "subscribed"), onlyDirect = true))
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "subscribed"), onlyDirect = false))
    }
}
