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

    private fun ids(list: List<NewNotifications.Fresh>) = list.map { it.notification.id }

    private fun updates(list: List<NewNotifications.Fresh>) = list.filter { it.update }.map { it.notification.id }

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
    fun `new activity on a thread seen before is an update, also after it left the inbox`() {
        val tracker = NewNotifications()
        tracker.update(listOf(thread("pr", 1)))
        val pushed = tracker.update(listOf(thread("pr", 2), thread("new", 3)))
        assertEquals(listOf("pr", "new"), ids(pushed))
        assertEquals(listOf("pr"), updates(pushed))
        assertEquals("read on GitHub: gone from the unread inbox", emptyList<String>(), ids(tracker.update(emptyList())))
        val again = tracker.update(listOf(thread("pr", 5)))
        assertEquals(listOf("pr"), ids(again))
        assertEquals("still known after it left the inbox", listOf("pr"), updates(again))
        assertEquals("the same activity again: nothing", emptyList<String>(), ids(tracker.update(listOf(thread("pr", 5)))))
    }

    @Test
    fun `a thread back with no newer activity does not pop up again`() {
        val tracker = NewNotifications()
        tracker.update(listOf(thread("a", 4)))
        tracker.update(emptyList())
        assertEquals(emptyList<String>(), ids(tracker.update(listOf(thread("a", 4)))))
    }

    @Test
    fun `remembers a bounded number of threads`() {
        val tracker = NewNotifications()
        tracker.update(listOf(thread("old", 1)))
        repeat(NewNotifications.MAX_REMEMBERED) { tracker.update(listOf(thread("t$it", 2))) }
        tracker.update(emptyList())
        val back = tracker.update(listOf(thread("old", 3)))
        assertEquals(listOf("old"), ids(back))
        assertEquals("forgotten: popped up as new", emptyList<String>(), updates(back))
    }

    @Test
    fun `only direct reasons when asked`() {
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "review_requested"), onlyDirect = true))
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "mention"), onlyDirect = true))
        assertFalse(NewNotifications.wanted(thread("a", 1, reason = "subscribed"), onlyDirect = true))
        assertTrue(NewNotifications.wanted(thread("a", 1, reason = "subscribed"), onlyDirect = false))
    }
}
