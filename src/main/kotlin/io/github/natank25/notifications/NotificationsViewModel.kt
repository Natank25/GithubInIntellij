package io.github.natank25.notifications

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.SubjectsApi
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.SubjectsRead
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** Where notifications come from: [io.github.natank25.api.NotificationsApi] in production, a fake in tests. */
interface NotificationsSource {
    suspend fun list(all: Boolean, participating: Boolean, ifModifiedSince: String?): NotificationsPage
    suspend fun markRead(threadId: String)
    suspend fun markDone(threadId: String)
    suspend fun unsubscribe(threadId: String)
    suspend fun markAllRead(repository: String?, before: Instant)

    /** The state and last events of issues and pull requests [numbers] (at most [SubjectsApi.BATCH]) in [repository]; unknown ones left out. */
    suspend fun subjects(repository: String, numbers: List<Int>): SubjectsRead = SubjectsRead(null, emptyMap())

    /** One issue's or pull request's state and events with their text, and the viewer's login. */
    suspend fun thread(repository: String, number: Int): Pair<String?, SubjectInfo?> = null to null

    /** A CI notification's run and its jobs; null when the run isn't found. */
    suspend fun ciRun(notification: GitHubNotification): CiRun? = null
}

data class CiRun(val run: WorkflowRun, val jobs: List<WorkflowJob>)

/**
 * An expanded notification. [lastReadAt] is the thread's when it was expanded: expanding marks it read, and the
 * divider stays where it was while it is open. [info] for issues and pull requests, [ci] for CI notifications
 * ([ciMissing] when its run wasn't found).
 */
data class ThreadDetails(
    val lastReadAt: Instant?,
    val loading: Boolean = true,
    val info: SubjectInfo? = null,
    val ci: CiRun? = null,
    val ciMissing: Boolean = false,
    val error: GitHubApiError? = null,
)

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
    /** The issue's or pull request's state and last events of threads, by thread id, read with the threads. */
    val subjects: Map<String, SubjectInfo> = emptyMap(),
    /** The login the inbox belongs to, from the subjects' read. */
    val viewer: String? = null,
    /** Expanded threads, by id. */
    val expanded: Map<String, ThreadDetails> = emptyMap(),
    /** Threads shown although the repository filter hides them (a popup asked for them). */
    val revealed: Set<String> = emptySet(),
) {
    val visible: List<GitHubNotification>
        get() = threads.filter { matches(it) || it.id in revealed }

    /** Revealed threads that the filter would hide: the list says so. */
    val shownDespiteFilter: Boolean get() = threads.any { it.id in revealed && !matches(it) }

    private fun matches(thread: GitHubNotification) = filter.repository == null || thread.repository.equals(filter.repository, ignoreCase = true)

    fun stateOf(threadId: String): SubjectState? = subjects[threadId]?.state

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
    /**
     * How long a thread's subject read stays good though the thread didn't change: GitHub doesn't move a thread's
     * `updated_at` for every event (a mention from another pull request).
     */
    private val subjectsMaxAge: Duration = 10.minutes,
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

    /** A read of a thread's subject: the thread's time then, and when it was read. */
    private data class Read(val updatedAt: Instant, val at: Instant)

    /** Threads whose subject was read: read again once they change, or after [subjectsMaxAge]. */
    private val statesRead = ConcurrentHashMap<String, Read>()

    /** Expanded threads' details read, likewise. */
    private val detailsRead = ConcurrentHashMap<String, Pair<Read, ThreadDetails>>()

    private fun fresh(read: Read?, thread: GitHubNotification) =
        read != null && read.updatedAt == thread.updatedAt && read.at.plus(subjectsMaxAge.toJavaDuration()) > clock()

    /** Loading expanded threads' details, by id. */
    private val detailJobs = ConcurrentHashMap<String, Job>()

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
     * [known] with the state and events of [threads]' issues and pull requests that are new or changed since they were
     * read, one request per repository and [SubjectsApi.BATCH] numbers; only [threads]' ones kept. A failed
     * request is tried again at the next read. Also the viewer's login, when a request said.
     */
    private suspend fun withSubjects(threads: List<GitHubNotification>, known: Map<String, SubjectInfo>): Pair<Map<String, SubjectInfo>, String?> {
        val changed = known.toMutableMap()
        var viewer: String? = null
        val stale = threads.filter { (it.subject == NotificationSubject.ISSUE || it.subject == NotificationSubject.PULL_REQUEST) && it.number != null && !fresh(statesRead[it.id], it) }
        for ((repository, inRepository) in stale.groupBy { it.repository }) {
            for (numbers in inRepository.mapNotNull { it.number }.distinct().chunked(SubjectsApi.BATCH)) {
                val read = try {
                    source.subjects(repository, numbers)
                } catch (e: GitHubApiException) {
                    continue
                }
                viewer = read.viewer ?: viewer
                val now = clock()
                for (thread in inRepository.filter { it.number in numbers }) {
                    statesRead[thread.id] = Read(thread.updatedAt, now)
                    read.subjects[thread.number]?.let { changed[thread.id] = it } ?: changed.remove(thread.id)
                }
            }
        }
        val ids = threads.map { it.id }.toSet()
        statesRead.keys.retainAll(ids)
        detailsRead.keys.retainAll(ids)
        return changed.filterKeys { it in ids } to viewer
    }

    /** Reads the whole inbox again now. */
    fun refresh() = start()

    fun setFilter(filter: NotificationsFilter) {
        val previous = _state.value.filter
        if (filter == previous) return
        _state.update { it.copy(filter = filter, revealed = emptySet()) }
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
            // Read with the threads, so they show (and pop up) in their state, with what happened, at once; an
            // unchanged inbox's subjects too once their read is old.
            val subjects = withSubjects(threads ?: _state.value.threads, _state.value.subjects)
            _state.update { s ->
                if (s.filter.showRead != filter.showRead || s.filter.participating != filter.participating) return@update s.copy(loading = false)
                if (threads == null) s.copy(loading = false, error = null, loaded = true, subjects = s.subjects + subjects.first, viewer = subjects.second ?: s.viewer)
                else s.copy(
                    threads = withLocalChanges(threads, s.threads, s.expanded.keys + s.revealed), loading = false, error = null, loaded = true,
                    subjects = subjects.first, viewer = subjects.second ?: s.viewer,
                )
            }
            // Expanded threads that changed show their new events.
            _state.value.let { s -> s.expanded.keys.forEach { id -> s.threads.firstOrNull { it.id == id }?.let { t -> if (!fresh(detailsRead[id]?.first, t)) load(t) } } }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: GitHubApiException) {
            _state.update { it.copy(loading = false, error = e.error, loaded = true) }
        }
    }

    /**
     * [threads] with the changes made here; [kept] ids of [before] stay although GitHub left them out (an expanded
     * thread, read on expanding, drops out of the unread inbox).
     */
    private fun withLocalChanges(threads: List<GitHubNotification>, before: List<GitHubNotification>, kept: Set<String>): List<GitHubNotification> {
        val listed = threads.mapTo(HashSet()) { it.id }
        val keep = before.filter { it.id in kept && it.id !in listed }
        return (threads + keep).sortedByDescending { it.updatedAt }
            .filterNot { thread -> doneLocally[thread.id]?.let { !thread.updatedAt.isAfter(it) } == true }
            .map { thread ->
                if (readLocally[thread.id]?.let { !thread.updatedAt.isAfter(it) } == true) thread.copy(unread = false, lastReadAt = maxOf(thread.lastReadAt ?: Instant.MIN, readAt(thread)))
                else thread
            }
    }

    private fun readAt(thread: GitHubNotification): Instant = readTimes[thread.id] ?: thread.updatedAt

    /** When threads were marked read here: their last read until GitHub says. */
    private val readTimes = HashMap<String, Instant>()

    /**
     * Expands [threadId]: reads its events with their text (a CI notification: its run's jobs) and marks it read.
     * The divider stays at the last read it had now.
     */
    fun expand(threadId: String) {
        val thread = _state.value.threads.firstOrNull { it.id == threadId } ?: return
        if (threadId in _state.value.expanded) return
        val cached = detailsRead[threadId]?.takeIf { fresh(it.first, thread) }?.second
        _state.update { it.copy(expanded = it.expanded + (threadId to (cached?.copy(lastReadAt = thread.lastReadAt) ?: ThreadDetails(thread.lastReadAt)))) }
        if (cached == null) load(thread)
        markRead(threadId)
    }

    fun collapse(threadId: String) {
        detailJobs.remove(threadId)?.cancel()
        _state.update { it.copy(expanded = it.expanded - threadId) }
    }

    /** Shows [ids] even if the repository filter hides them. */
    fun reveal(ids: Collection<String>) {
        _state.update { it.copy(revealed = it.revealed + ids) }
    }

    fun hideRevealed() {
        _state.update { it.copy(revealed = emptySet()) }
    }

    private fun load(thread: GitHubNotification) {
        detailJobs.remove(thread.id)?.cancel()
        detailJobs[thread.id] = scope.launch {
            val details = try {
                val number = thread.number
                when {
                    thread.subject == NotificationSubject.CHECK_SUITE -> source.ciRun(thread).let { ThreadDetails(null, loading = false, ci = it, ciMissing = it == null) }
                    number != null -> {
                        val (viewer, info) = source.thread(thread.repository, number)
                        if (viewer != null) _state.update { it.copy(viewer = it.viewer ?: viewer) }
                        ThreadDetails(null, loading = false, info = info ?: SubjectInfo(null))
                    }
                    else -> ThreadDetails(null, loading = false, info = SubjectInfo(null))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val error = (e as? GitHubApiException)?.error ?: GitHubApiError.Network(e.message ?: e.javaClass.simpleName)
                _state.update { s -> s.expanded[thread.id]?.let { s.copy(expanded = s.expanded + (thread.id to it.copy(loading = false, error = error))) } ?: s }
                return@launch
            }
            val now = clock()
            detailsRead[thread.id] = Read(thread.updatedAt, now) to details
            // The row's summary from this newer read too.
            details.info?.takeIf { thread.number != null }?.let { statesRead[thread.id] = Read(thread.updatedAt, now) }
            _state.update { s ->
                val subjects = details.info?.takeIf { thread.number != null }?.let { s.subjects + (thread.id to it) } ?: s.subjects
                val open = s.expanded[thread.id] ?: return@update s.copy(subjects = subjects)
                s.copy(expanded = s.expanded + (thread.id to details.copy(lastReadAt = open.lastReadAt)), subjects = subjects)
            }
        }
    }

    fun markRead(threadId: String) {
        val thread = _state.value.threads.firstOrNull { it.id == threadId && it.unread } ?: return
        readLocally[threadId] = thread.updatedAt
        readTimes[threadId] = clock()
        setUnread(setOf(threadId), false)
        scope.launch {
            try {
                source.markRead(threadId)
            } catch (e: GitHubApiException) {
                readLocally.remove(threadId)
                readTimes.remove(threadId)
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
        state.visible.filter { it.id in ids }.forEach { readLocally[it.id] = it.updatedAt; readTimes[it.id] = now }
        setUnread(ids, false)
        scope.launch {
            try {
                source.markAllRead(state.filter.repository, now)
            } catch (e: GitHubApiException) {
                ids.forEach { readLocally.remove(it); readTimes.remove(it) }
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

    /** Marked read here, a thread's last read is now (as GitHub's will be); the expanded ones keep theirs for the divider. */
    private fun setUnread(ids: Set<String>, unread: Boolean) = _state.update { s ->
        s.copy(threads = s.threads.map { if (it.id in ids) (if (unread) it.copy(unread = true) else it.copy(unread = false, lastReadAt = readAt(it))) else it })
    }
}
