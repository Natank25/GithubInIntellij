package io.github.natank25.pullrequests.review

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.NewReviewComment
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * What a diff viewer needs to show a pull request's threads and add comments; put on the diff request by the Files
 * Changed tab. [headOid] is the head commit the diff shows, which new comments are made on.
 */
data class ReviewDiffInfo(val repo: RepoCoordinates, val number: Int, val path: String, val pullRequestId: String, val headOid: String) {
    companion object {
        val KEY: Key<ReviewDiffInfo> = Key.create("GHInPlace.ReviewDiffInfo")
    }
}

data class ReviewThreadsState(
    val threads: List<ReviewThread> = emptyList(),
    /** The viewer's review that is not submitted yet. */
    val pendingReview: PendingReview? = null,
    /** Paths of the files the viewer marked as viewed. */
    val viewedFiles: Set<String> = emptySet(),
    val loaded: Boolean = false,
    val error: GitHubApiError? = null,
)

/** Where a new comment goes: into the pending review (starting one if needed), or posted at once on its own. */
enum class NewCommentMode { REVIEW, SINGLE }

/**
 * A comment being written in a diff, before it is sent: under [line] (0-based) of [side], from [startLine] for
 * several lines. Kept here, not in the viewer, so it survives switching between side-by-side and unified.
 */
class NewCommentDraft(val path: String, val side: DiffSide, val line: Int, val startLine: Int?) {
    val id: String = java.util.UUID.randomUUID().toString()
    val text = MutableStateFlow("")

    fun toComment(body: String) = NewReviewComment(
        path, line + 1, side,
        startLine?.takeIf { it < line }?.plus(1), side.takeIf { startLine != null && startLine < line },
        body.trim(),
    )
}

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
    private val drafts = ConcurrentHashMap<Pair<RepoCoordinates, Int>, MutableStateFlow<List<NewCommentDraft>>>()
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
    internal fun put(repo: RepoCoordinates, number: Int, threads: List<ReviewThread>, pendingReview: PendingReview? = null) {
        states.computeIfAbsent(repo to number) { MutableStateFlow(ReviewThreadsState()) }.value =
            ReviewThreadsState(threads, pendingReview, loaded = true)
    }

    /** The comments being written in diffs of pull request [number]. */
    fun drafts(repo: RepoCoordinates, number: Int): StateFlow<List<NewCommentDraft>> = draftsFlow(repo, number).asStateFlow()

    /** Opens a new comment under [line] of [side] (from [startLine] for several), or returns the one already there. */
    fun startDraft(repo: RepoCoordinates, number: Int, path: String, side: DiffSide, line: Int, startLine: Int? = null): NewCommentDraft {
        val flow = draftsFlow(repo, number)
        flow.value.firstOrNull { it.path == path && it.side == side && it.line == line }?.let { return it }
        val draft = NewCommentDraft(path, side, line, startLine?.takeIf { it < line })
        flow.update { it + draft }
        return draft
    }

    fun cancelDraft(repo: RepoCoordinates, number: Int, draft: NewCommentDraft) {
        draftsFlow(repo, number).update { list -> list.filter { it !== draft } }
    }

    private fun draftsFlow(repo: RepoCoordinates, number: Int) = drafts.computeIfAbsent(repo to number) { MutableStateFlow(emptyList()) }

    /**
     * Sends [draft]: into the pending review (starting one on the diff's head commit when there is none), or as a
     * single comment. The draft closes once it is sent.
     */
    suspend fun send(info: ReviewDiffInfo, draft: NewCommentDraft, mode: NewCommentMode): GitHubApiError? {
        val comment = draft.toComment(draft.text.value)
        return change(info.repo, info.number) {
            when (mode) {
                NewCommentMode.SINGLE -> repository.addSingleComment(info.repo, info.number, info.pullRequestId, info.headOid, comment)
                NewCommentMode.REVIEW -> {
                    // Asked again, not taken from the state: a review submitted on GitHub meanwhile is gone.
                    val pending = repository.pendingReview(info.repo, info.number)
                    if (pending != null) repository.addReviewThread(info.repo, pending.id, comment)
                    else repository.startReview(info.repo, info.pullRequestId, info.headOid, comment)
                }
            }
            cancelDraft(info.repo, info.number, draft)
        }
    }

    /** Submits the pending review (or, without one, a review with only [body]) as [event]. */
    suspend fun submitReview(info: ReviewDiffInfo, pr: PullRequest, event: ReviewEvent, body: String): GitHubApiError? =
        change(info.repo, info.number) { repository.submitReview(info.repo, pr, event, body.trim()) }

    /**
     * Marks [paths] as viewed or not. Shown at once; put back if GitHub refuses. Does not reload: nothing else
     * changes.
     */
    suspend fun setViewed(repo: RepoCoordinates, number: Int, pullRequestId: String, paths: Collection<String>, viewed: Boolean): GitHubApiError? {
        val flow = states.computeIfAbsent(repo to number) { MutableStateFlow(ReviewThreadsState()) }
        val before = flow.value.viewedFiles
        flow.update { it.copy(viewedFiles = if (viewed) it.viewedFiles + paths else it.viewedFiles - paths.toSet()) }
        return try {
            paths.forEach { repository.setFileViewed(repo, pullRequestId, it, viewed) }
            null
        } catch (e: GitHubApiException) {
            flow.update { it.copy(viewedFiles = before) }
            e.error
        }
    }

    suspend fun discardReview(repo: RepoCoordinates, number: Int, reviewId: String): GitHubApiError? =
        change(repo, number) { repository.discardReview(repo, number, reviewId) }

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
                flow.value = coroutineScope {
                    val threads = async { repository.reviewThreads(repo, number) }
                    val pending = async { repository.pendingReview(repo, number) }
                    val viewed = async { repository.viewedFiles(repo, number) }
                    ReviewThreadsState(threads.await(), pending.await(), viewed.await(), loaded = true)
                }
            } catch (e: GitHubApiException) {
                flow.update { it.copy(error = e.error) }
            }
        }
    }
}
