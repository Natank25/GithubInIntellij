package io.github.natank25.notifications

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.SubjectsRead
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class NotificationsViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private val t0 = Instant.parse("2026-12-17T09:00:00Z")

    private fun thread(id: String, repository: String = "octo/hello", unread: Boolean = true, updatedAt: Instant = t0) =
        GitHubNotification(id, unread, "mention", updatedAt, "Thread $id", NotificationSubject.ISSUE, repository, 1, "https://github.com/$repository/issues/1")

    private val unread = listOf(thread("1"), thread("2", repository = "octo/tools"), thread("3"))
    private val all = unread + thread("4", unread = false)

    private class Request(val all: Boolean, val participating: Boolean, val ifModifiedSince: String?)

    private inner class FakeSource : NotificationsSource {
        val requests: MutableList<Request> = java.util.Collections.synchronizedList(mutableListOf())
        val calls = mutableListOf<String>()
        var fail: GitHubApiError? = null
        /** The next answers to [list]; the last one repeats. */
        var pages = mutableListOf<NotificationsPage>()

        var failList: GitHubApiError? = null

        override suspend fun list(all: Boolean, participating: Boolean, ifModifiedSince: String?): NotificationsPage {
            requests += Request(all, participating, ifModifiedSince)
            failList?.let { throw GitHubApiException(it) }
            return if (pages.isNotEmpty()) (if (pages.size > 1) pages.removeAt(0) else pages[0])
            else NotificationsPage(if (all) this@NotificationsViewModelTest.all else unread, "LM", null)
        }
        override suspend fun markRead(threadId: String) = call("read $threadId")
        override suspend fun markDone(threadId: String) = call("done $threadId")
        override suspend fun unsubscribe(threadId: String) = call("unsubscribe $threadId")
        override suspend fun markAllRead(repository: String?, before: Instant) = call("all read $repository")

        val stateReads: MutableList<Pair<String, List<Int>>> = java.util.Collections.synchronizedList(mutableListOf())
        @Volatile var failStates = false
        @Volatile var states: Map<Int, SubjectState> = mapOf(1 to SubjectState.CLOSED)
        override suspend fun subjects(repository: String, numbers: List<Int>): SubjectsRead {
            stateReads += repository to numbers
            if (failStates) throw GitHubApiException(GitHubApiError.Network("down"))
            return SubjectsRead("me", states.filterKeys { it in numbers }.mapValues { SubjectInfo(it.value) })
        }

        val threadReads: MutableList<Pair<String, Int>> = java.util.Collections.synchronizedList(mutableListOf())
        @Volatile var threadInfo = SubjectInfo(SubjectState.OPEN, listOf(ThreadEvent(ThreadEventKind.COMMENTED, t0, "carol", excerpt = "Hello")))
        override suspend fun thread(repository: String, number: Int): Pair<String?, SubjectInfo?> {
            threadReads += repository to number
            return "me" to threadInfo
        }
        private fun call(what: String) {
            fail?.let { throw GitHubApiException(it) }
            calls += what
        }
    }

    private fun started(source: FakeSource = FakeSource(), interval: Duration = 1.hours): Pair<NotificationsViewModel, FakeSource> {
        val model = NotificationsViewModel(scope, source, minimumInterval = interval, clock = { t0 })
        model.start()
        model.waitFor { it.loaded && !it.loading }
        return model to source
    }

    private fun NotificationsViewModel.waitFor(check: (NotificationsState) -> Boolean): NotificationsState =
        runBlocking { withTimeout(5_000) { state.first(check) } }

    private fun NotificationsState.ids() = visible.map { it.id }

    private val NotificationsState.subjectStates get() = subjects.mapValues { it.value.state }.filterValues { it != null }

    @Test
    fun `the unread inbox, counted, by repository`() {
        val (model, source) = started()
        assertEquals(listOf("1", "2", "3"), model.state.value.ids())
        assertEquals(3, model.state.value.unreadCount)
        assertEquals(listOf("octo/hello", "octo/tools"), model.state.value.repositories)
        model.setFilter(NotificationsFilter(repository = "octo/tools"))
        assertEquals(listOf("2"), model.state.value.ids())
        assertEquals("the count stays the whole inbox's", 3, model.state.value.unreadCount)
        assertEquals("a repository is filtered here", 1, source.requests.size)
    }

    @Test
    fun `showing read ones and participating only read again`() {
        val (model, source) = started()
        model.setFilter(NotificationsFilter(showRead = true, participating = true))
        model.waitFor { it.ids() == listOf("1", "2", "3", "4") }
        val last = source.requests.last()
        assertTrue(last.all && last.participating)
        assertEquals("a new filter reads from scratch", null, last.ifModifiedSince)
    }

    @Test
    fun `polls ask only for changes, and an unchanged inbox keeps its threads`() = runBlocking {
        val source = FakeSource().apply {
            pages = mutableListOf(NotificationsPage(unread, "LM", null), NotificationsPage(null, "LM", null))
        }
        val (model, _) = started(source, interval = 20.milliseconds)
        withTimeout(5_000) { while (source.requests.size < 3) delay(10) }
        assertEquals(listOf(null, "LM", "LM"), source.requests.take(3).map { it.ifModifiedSince })
        assertEquals(listOf("1", "2", "3"), model.state.value.ids())
    }

    @Test
    fun `read at once and sent, undone and reported when refused`(): Unit = runBlocking {
        val (model, source) = started()
        model.markRead("1")
        assertEquals(2, model.state.value.unreadCount)
        withTimeout(5_000) { while (source.calls.isEmpty()) delay(10) }
        assertEquals(listOf("read 1"), source.calls)
        source.fail = GitHubApiError.Unauthorized
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.failures.first() } }
        model.markRead("2")
        assertEquals(NotificationFailure(NotificationAction.READ, GitHubApiError.Unauthorized), failure.await())
        model.waitFor { s -> s.threads.first { it.id == "2" }.unread }
    }

    @Test
    fun `done leaves at once and comes back in its place when refused`(): Unit = runBlocking {
        val (model, source) = started()
        source.fail = GitHubApiError.Unauthorized
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.failures.first() } }
        model.markDone("2")
        assertEquals(NotificationAction.DONE, failure.await().action)
        model.waitFor { it.ids() == listOf("1", "2", "3") }
    }

    @Test
    fun `unsubscribing also marks done`() = runBlocking {
        val (model, source) = started()
        model.unsubscribe("3")
        assertEquals(listOf("1", "2"), model.state.value.ids())
        withTimeout(5_000) { while (source.calls.size < 2) delay(10) }
        assertEquals(listOf("unsubscribe 3", "done 3"), source.calls)
    }

    @Test
    fun `an answer no newer than a local change doesn't undo it, new activity does`() {
        val source = FakeSource()
        val (model, _) = started(source)
        model.markRead("1")
        model.markDone("3")
        model.refresh()
        // The state after this read can equal the one before it, so wait for the request, not for a state change
        // (a StateFlow skips a value equal to the last one seen).
        runBlocking { withTimeout(5_000) { while (source.requests.size < 2) delay(5) } }
        val state = model.waitFor { !it.loading }
        assertEquals(listOf("1", "2"), state.ids())
        assertEquals(false, state.threads.first { it.id == "1" }.unread)
        source.pages = mutableListOf(NotificationsPage(listOf(thread("1", updatedAt = t0.plusSeconds(60)), thread("3", updatedAt = t0.plusSeconds(60))), "LM2", null))
        model.refresh()
        val newer = model.waitFor { it.ids() == listOf("1", "3") }
        assertTrue(newer.threads.all { it.unread })
    }

    @Test
    fun `all read in the filtered repository only`() = runBlocking {
        val (model, source) = started()
        model.setFilter(NotificationsFilter(repository = "octo/hello"))
        model.markAllRead()
        assertEquals(1, model.state.value.unreadCount)
        withTimeout(5_000) { while (source.calls.isEmpty()) delay(10) }
        assertEquals(listOf("all read octo/hello"), source.calls)
    }

    @Test
    fun `a failed read is shown and the threads stay`() {
        val source = FakeSource()
        val (model, _) = started(source)
        source.failList = GitHubApiError.Unauthorized
        model.refresh()
        val state = model.waitFor { it.error != null && !it.loading }
        assertEquals(GitHubApiError.Unauthorized, state.error)
        assertEquals(listOf("1", "2", "3"), state.ids())
    }

    @Test
    fun `issue and pull request states are read per repository with the threads, again only for changed threads`() {
        val source = FakeSource()
        val release = thread("9").copy(subject = NotificationSubject.RELEASE, number = null)
        source.pages = mutableListOf(NotificationsPage(unread + release, "LM", null))
        val (model, _) = started(source)
        val state = model.state.value
        assertEquals("with the threads, in the same update", mapOf("1" to SubjectState.CLOSED, "2" to SubjectState.CLOSED, "3" to SubjectState.CLOSED), state.subjectStates)
        assertEquals("one read per repository, each number once; no release",
            setOf("octo/hello" to listOf(1), "octo/tools" to listOf(1)), source.stateReads.toSet())

        // Thread 3 changed: only its state is read again; unknown now, so it is dropped. Thread 2 is gone.
        source.states = emptyMap()
        source.pages = mutableListOf(NotificationsPage(listOf(thread("1"), thread("3", updatedAt = t0.plusSeconds(60))), "LM2", null))
        model.refresh()
        val after = model.waitFor { "3" !in it.subjectStates && "2" !in it.subjectStates }
        assertEquals(mapOf("1" to SubjectState.CLOSED), after.subjectStates)
        assertEquals(3, source.stateReads.size)
        assertEquals("octo/hello" to listOf(1), source.stateReads.last())
    }

    @Test
    fun `a failed state read is tried again at the next read`() {
        val source = FakeSource().apply { failStates = true }
        val (model, _) = started(source)
        runBlocking { withTimeout(5_000) { while (source.stateReads.size < 2) delay(10) } }
        assertTrue(model.state.value.subjectStates.isEmpty())
        source.failStates = false
        model.refresh()
        assertEquals(3, model.waitFor { it.subjectStates.size == 3 }.subjectStates.size)
    }

    @Test
    fun `expanding reads the thread with its text, marks it read and keeps the last read it had`() = runBlocking {
        val lastRead = t0.minusSeconds(600)
        val source = FakeSource().apply { pages = mutableListOf(NotificationsPage(listOf(thread("1").copy(lastReadAt = lastRead)), "LM", null)) }
        val (model, _) = started(source)
        model.expand("1")
        val state = model.waitFor { it.expanded["1"]?.loading == false }
        val details = state.expanded.getValue("1")
        assertEquals("the divider stays where it was", lastRead, details.lastReadAt)
        assertEquals("Hello", details.info!!.events.single().excerpt)
        assertEquals(listOf("octo/hello" to 1), source.threadReads.toList())
        assertEquals(false, state.threads.single().unread)
        assertEquals("read here now", t0, state.threads.single().lastReadAt)
        withTimeout(5_000) { while (source.calls.isEmpty()) delay(10) }
        assertEquals(listOf("read 1"), source.calls)

        // Collapsed and expanded again with nothing new: no new read, and the divider moves to the new last read.
        model.collapse("1")
        model.expand("1")
        assertEquals(t0, model.state.value.expanded.getValue("1").lastReadAt)
        assertEquals(1, source.threadReads.size)
    }

    @Test
    fun `an expanded thread stays listed when the unread inbox no longer has it`() = runBlocking {
        val source = FakeSource()
        val (model, _) = started(source)
        model.expand("1")
        source.pages = mutableListOf(NotificationsPage(listOf(thread("2", repository = "octo/tools"), thread("3")), "LM2", null))
        model.refresh()
        runBlocking { withTimeout(5_000) { while (source.requests.size < 2) delay(5) } }
        val state = model.waitFor { !it.loading && it.threads.any { t -> t.id == "3" } }
        assertEquals(setOf("1", "2", "3"), state.ids().toSet())
        model.collapse("1")
        model.refresh()
        assertEquals("gone at the next read once collapsed", listOf("2", "3"), model.waitFor { it.ids() == listOf("2", "3") }.ids())
    }

    @Test
    fun `revealed threads show despite the repository filter until the filter changes`() {
        val (model, _) = started()
        model.setFilter(NotificationsFilter(repository = "octo/tools"))
        model.reveal(listOf("1"))
        assertEquals(listOf("1", "2"), model.state.value.ids())
        assertTrue(model.state.value.shownDespiteFilter)
        model.setFilter(NotificationsFilter())
        assertEquals(false, model.state.value.shownDespiteFilter)
        model.setFilter(NotificationsFilter(repository = "octo/tools"))
        assertEquals(listOf("2"), model.state.value.ids())
    }

    @Test
    fun `subjects are read again after a while though GitHub didn't move the thread's time`() = runBlocking {
        val now = java.util.concurrent.atomic.AtomicReference(t0)
        val source = FakeSource().apply { pages = mutableListOf(NotificationsPage(listOf(thread("1")), "LM", null), NotificationsPage(null, "LM", null)) }
        val model = NotificationsViewModel(scope, source, minimumInterval = 1.hours, clock = { now.get() }, subjectsMaxAge = kotlin.time.Duration.parse("10m"))
        model.start()
        model.waitFor { it.loaded && !it.loading }
        assertEquals(1, source.stateReads.size)
        model.refresh()
        withTimeout(5_000) { while (source.requests.size < 2) delay(5) }
        model.waitFor { !it.loading }
        assertEquals("still fresh", 1, source.stateReads.size)
        now.set(t0.plusSeconds(11 * 60))
        source.states = mapOf(1 to SubjectState.MERGED)
        model.refresh()
        assertEquals("an unchanged inbox (304) gets its old subjects read again", SubjectState.MERGED, model.waitFor { it.stateOf("1") == SubjectState.MERGED }.stateOf("1"))
        assertEquals(2, source.stateReads.size)
    }

    @Test
    fun `an expanded thread's read also updates its row`() = runBlocking {
        val source = FakeSource()
        val (model, _) = started(source)
        model.expand("1")
        val state = model.waitFor { it.expanded["1"]?.loading == false }
        assertEquals(source.threadInfo, state.subjects["1"])
    }
}
