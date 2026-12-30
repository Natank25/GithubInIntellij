package io.github.natank25.notifications

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.SubjectStatesApi
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.api.model.SubjectState
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Where notifications come from: [io.github.natank25.api.NotificationsApi] in production, a fake in tests. */
interface NotificationsSource {
    suspend fun list(all: Boolean, participating: Boolean, ifModifiedSince: String?): NotificationsPage
    suspend fun markRead(threadId: String)
    suspend fun markDone(threadId: String)
    suspend fun unsubscribe(threadId: String)
    suspend fun markAllRead(repository: String?, before: Instant)

    /** The state of issues and pull requests [numbers] (at most [SubjectStatesApi.BATCH]) in [repository]; unknown ones left out. */
    suspend fun subjectStates(repository: String, numbers: List<Int>): Map<Int, SubjectState> = emptyMap()
}

/** [showRead]: read threads too (GitHub's "All"); [repository]: "owner/name" only, filtered here. */
data class NotificationsFilter(val showRead: Boolean = false, val participating: Boolean = false, val repository: String? = null)

data class NotificationsState(
    val threads: List<GitHubNotification> = emptyList(),
    val filter: NotificationsFilter = NotificationsFilter(),
    val loading: Boolean = false,
    /** The last read failed; the threads are the ones read before. */
    val error: GitHubApiError? = null,
    /** Read at least once (an empty list then means an empty inbox). */
    val loaded: Boolean = false,
    /** The issue's or pull request's state of threads, by thread id, read after the threads. */
    val subjectStates: Map<String, SubjectState> = emptyMap(),
) {
    val visible: List<GitHubNotification>
        get() = threads.filter { filter.repository == null || it.repository.equals(filter.repository, ignoreCase = true) }

    /** Every unread thread loaded, whatever the repository filter: the tool window button's count. */
    val unreadCount: Int get() = threads.count { it.unread }

    /** The repositories with notifications, for the repository filter. */
    val repositories: List<String> get() = threads.map { it.repository }.distinct().sortedBy { it.lowercase() }
}

/** A change GitHub refused (it was undone). */
enum class NotificationAction { READ, DONE, UNSUBSCRIBE, ALL_READ }

data class NotificationFailure(val action: NotificationAction, val error: GitHubApiError)

/**
 * The inbox: reads it now and then at GitHub's poll interval (at least [minimumInterval]), asking only for changes
 * (`If-Modified-Since`). Read, done, unsubscribe and "all read" show at once and are undone when GitHub refuses;
 * a read that started before such a change can't undo it.
 */
class NotificationsViewModel(
    private val scope: CoroutineScope,
    private val source: NotificationsSource,
    private val minimumInterval: Duration = 60.seconds,
    private val clock: () -> Instant = Instant::now,
) {
    private val _state = MutableStateFlow(NotificationsState())
    val state: StateFlow<NotificationsState> = _state.asStateFlow()

    private val _failures = MutableSharedFlow<NotificationFailure>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val failures: SharedFlow<NotificationFailure> = _failures.asSharedFlow()

    private val reading = Mutex()
    private var lastModified: String? = null
    private var pollInterval: Duration = minimumInterval
    private var pollJob: Job? = null

    /** Threads marked read here, with their time then: a read answer no newer doesn't make them unread again. */
    private val readLocally = HashMap<String, Instant>()

    /** Threads taken out here (done), likewise. */
    private val doneLocally = HashMap<String, Instant>()

    /** Threads whose subject's state was read, with their time then: read again once they change. */
    private val statesRead = ConcurrentHashMap<String, Instant>()

    /** Reads now and then keeps reading; again from scratch when called again (refresh). */
    fun start() {
        pollJob?.cancel()
        lastModified = null
        pollJob = scope.launch {
            while (true) {
                read()
                delay(maxOf(pollInterval, minimumInterval))
            }
        }
    }

    /**
     * [known] with the state of [threads]' issues and pull requests that are new or changed since their state was
     * read, one request per repository and [SubjectStatesApi.BATCH] numbers; only [threads]' ones kept. A failed
     * request is tried again at the next read.
     */
    private suspend fun withStates(threads: List<GitHubNotification>, known: Map<String, SubjectState>): Map<String, SubjectState> {
        val changed = known.toMutableMap()
        val stale = threads.filter { (it.subject == NotificationSubject.ISSUE || it.subject == NotificationSubject.PULL_REQUEST) && it.number != null && statesRead[it.id] != it.updatedAt }
        for ((repository, inRepository) in stale.groupBy { it.repository }) {
            for (numbers in inRepository.mapNotNull { it.number }.distinct().chunked(SubjectStatesApi.BATCH)) {
                val states = try {
                    source.subjectStates(repository, numbers)
                } catch (e: GitHubApiException) {
                    continue
                }
                for (thread in inRepository.filter { it.number in numbers }) {
                    statesRead[thread.id] = thread.updatedAt
                    states[thread.number]?.let { changed[thread.id] = it } ?: changed.remove(thread.id)
                }
            }
        }
        val ids = threads.map { it.id }.toSet()
        statesRead.keys.retainAll(ids)
        return changed.filterKeys { it in ids }
    }

    /** Reads the whole inbox again now. */
    fun refresh() = start()

    fun setFilter(filter: NotificationsFilter) {
        val previous = _state.value.filter
        if (filter == previous) return
        _state.update { it.copy(filter = filter) }
        if (filter.showRead != previous.showRead || filter.participating != previous.participating) {
            _state.update { it.copy(threads = emptyList(), loaded = false) }
            start()
        }
    }

    private suspend fun read() = reading.withLock {
        val filter = _state.value.filter
        _state.update { it.copy(loading = true) }
        try {
            val page = source.list(filter.showRead, filter.participating, lastModified)
            page.pollInterval?.let { pollInterval = it.seconds }
            lastModified = page.lastModified
            val threads = page.threads
            // Read with the threads, so they show (and pop up) in their state at once.
            val states = threads?.let { withStates(it, _state.value.subjectStates) }
            _state.update { s ->
                if (s.filter.showRead != filter.showRead || s.filter.participating != filter.participating) return@update s.copy(loading = false)
                if (threads == null) s.copy(loading = false, error = null, loaded = true)
                else s.copy(threads = withLocalChanges(threads), loading = false, error = null, loaded = true, subjectStates = states ?: s.subjectStates)
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: GitHubApiException) {
            _state.update { it.copy(loading = false, error = e.error, loaded = true) }
        }
    }

    private fun withLocalChanges(threads: List<GitHubNotification>): List<GitHubNotification> = threads
        .filterNot { thread -> doneLocally[thread.id]?.let { !thread.updatedAt.isAfter(it) } == true }
        .map { thread -> if (thread.unread && readLocally[thread.id]?.let { !thread.updatedAt.isAfter(it) } == true) thread.copy(unread = false) else thread }

    fun markRead(threadId: String) {
        val thread = _state.value.threads.firstOrNull { it.id == threadId && it.unread } ?: return
        readLocally[threadId] = thread.updatedAt
        setUnread(setOf(threadId), false)
        scope.launch {
            try {
                source.markRead(threadId)
            } catch (e: GitHubApiException) {
                readLocally.remove(threadId)
                setUnread(setOf(threadId), true)
                _failures.emit(NotificationFailure(NotificationAction.READ, e.error))
            }
        }
    }

    /** Takes the thread out of the inbox. */
    fun markDone(threadId: String) = takeOut(threadId, NotificationAction.DONE) { source.markDone(threadId) }

    /** Unsubscribes and takes the thread out, as GitHub's "Unsubscribe" does. */
    fun unsubscribe(threadId: String) = takeOut(threadId, NotificationAction.UNSUBSCRIBE) {
        source.unsubscribe(threadId)
        source.markDone(threadId)
    }

    /** Marks every shown thread read: in the filtered repository only, when there is one. */
    fun markAllRead() {
        val state = _state.value
        val ids = state.visible.filter { it.unread }.map { it.id }.toSet()
        if (ids.isEmpty()) return
        val now = clock()
        state.visible.filter { it.id in ids }.forEach { readLocally[it.id] = it.updatedAt }
        setUnread(ids, false)
        scope.launch {
            try {
                source.markAllRead(state.filter.repository, now)
            } catch (e: GitHubApiException) {
                ids.forEach(readLocally::remove)
                setUnread(ids, true)
                _failures.emit(NotificationFailure(NotificationAction.ALL_READ, e.error))
            }
        }
    }

    private fun takeOut(threadId: String, action: NotificationAction, call: suspend () -> Unit) {
        val threads = _state.value.threads
        val index = threads.indexOfFirst { it.id == threadId }.takeIf { it >= 0 } ?: return
        val thread = threads[index]
        doneLocally[threadId] = thread.updatedAt
        _state.update { s -> s.copy(threads = s.threads.filterNot { it.id == threadId }) }
        scope.launch {
            try {
                call()
            } catch (e: GitHubApiException) {
                doneLocally.remove(threadId)
                _state.update { s ->
                    if (s.threads.any { it.id == threadId }) s
                    else s.copy(threads = s.threads.toMutableList().apply { add(index.coerceAtMost(size), thread) })
                }
                _failures.emit(NotificationFailure(action, e.error))
            }
        }
    }

    private fun setUnread(ids: Set<String>, unread: Boolean) = _state.update { s ->
        s.copy(threads = s.threads.map { if (it.id in ids) it.copy(unread = unread) else it })
    }
}
