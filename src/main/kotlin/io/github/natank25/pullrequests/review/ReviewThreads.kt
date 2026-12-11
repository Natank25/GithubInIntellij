package io.github.natank25.pullrequests.review

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** What a diff viewer needs to show a pull request's threads; put on the diff request by the Files Changed tab. */
data class ReviewDiffInfo(val repo: RepoCoordinates, val number: Int, val path: String) {
    companion object {
        val KEY: Key<ReviewDiffInfo> = Key.create("GHInPlace.ReviewDiffInfo")
    }
}

data class ReviewThreadsState(val threads: List<ReviewThread> = emptyList(), val loaded: Boolean = false, val error: GitHubApiError? = null)

/** Where threads go in one file's diff. */
object ThreadPlacement {
    /** A thread under [line] (0-based) of [side]. */
    data class Placed(val thread: ReviewThread, val side: DiffSide, val line: Int)

    /** The file's current threads, by line; outdated ones have no line in this diff. */
    fun place(threads: List<ReviewThread>, path: String): List<Placed> = threads
        .filter { it.path == path && !it.isOutdated && it.line != null && it.line > 0 }
        .map { Placed(it, it.side, it.line!! - 1) }
        .sortedWith(compareBy({ it.side }, { it.line }))

    fun outdated(threads: List<ReviewThread>, path: String): List<ReviewThread> = threads.filter { it.path == path && (it.isOutdated || it.line == null) }
}

/**
 * The review threads of open pull requests, shared by every diff viewer showing them. Loads on first use and
 * again after each change made here or when the pull request changes.
 */
@Service(Service.Level.PROJECT)
class ReviewThreads(private val project: Project, private val scope: CoroutineScope) {
    private val states = ConcurrentHashMap<Pair<RepoCoordinates, Int>, MutableStateFlow<ReviewThreadsState>>()
    private val loading = ConcurrentHashMap<Pair<RepoCoordinates, Int>, Mutex>()
    private val repository get() = project.service<PullRequestsRepository>()

    init {
        project.messageBus.connect(scope).subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { repo, number ->
            states.keys.filter { it.first == repo && (number == null || it.second == number) }.forEach { refresh(it.first, it.second) }
        })
    }

    /** The threads of pull request [number]; starts loading them the first time. */
    fun state(repo: RepoCoordinates, number: Int): StateFlow<ReviewThreadsState> {
        var created = false
        val flow = states.computeIfAbsent(repo to number) { created = true; MutableStateFlow(ReviewThreadsState()) }
        if (created) refresh(repo, number)
        return flow.asStateFlow()
    }

    /** For tests: shows [threads] without asking GitHub. */
    internal fun put(repo: RepoCoordinates, number: Int, threads: List<ReviewThread>) {
        states.computeIfAbsent(repo to number) { MutableStateFlow(ReviewThreadsState()) }.value = ReviewThreadsState(threads, loaded = true)
    }

    fun refresh(repo: RepoCoordinates, number: Int) {
        scope.launch { load(repo, number) }
    }

    suspend fun reply(repo: RepoCoordinates, number: Int, threadId: String, body: String) =
        change(repo, number) { repository.replyToThread(repo, threadId, body.trim()) }

    suspend fun setResolved(repo: RepoCoordinates, number: Int, threadId: String, resolved: Boolean) =
        change(repo, number) { repository.setThreadResolved(repo, threadId, resolved) }

    suspend fun updateComment(repo: RepoCoordinates, number: Int, commentId: String, body: String) =
        change(repo, number) { repository.updateReviewComment(repo, commentId, body.trim()) }

    suspend fun deleteComment(repo: RepoCoordinates, number: Int, commentId: String) =
        change(repo, number) { repository.deleteReviewComment(repo, commentId) }

    /** Runs [action], then reloads; returns the failure, or null. */
    private suspend fun change(repo: RepoCoordinates, number: Int, action: suspend () -> Unit): GitHubApiError? = try {
        action()
        load(repo, number)
        null
    } catch (e: GitHubApiException) {
        e.error
    }

    private suspend fun load(repo: RepoCoordinates, number: Int) {
        val key = repo to number
        val flow = states.computeIfAbsent(key) { MutableStateFlow(ReviewThreadsState()) }
        loading.computeIfAbsent(key) { Mutex() }.withLock {
            try {
                val threads = repository.reviewThreads(repo, number)
                flow.value = ReviewThreadsState(threads, loaded = true)
            } catch (e: GitHubApiException) {
                flow.update { it.copy(error = e.error) }
            }
        }
    }
}
