package io.github.natank25.pullrequests.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestExtras
import io.github.natank25.api.model.Reviewer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Reads and changes one pull request; `PullRequestsRepository` in production. */
interface PullRequestDetailSource {
    suspend fun load(): PullRequestDetail
    suspend fun addComment(pr: PullRequest, body: String)
    suspend fun updateComment(commentId: String, body: String)
    suspend fun deleteComment(commentId: String)
    suspend fun submitReview(pr: PullRequest, event: ReviewEvent, body: String)

    /** The stack and merge queue; a part GitHub can't tell is null. */
    suspend fun extras(detail: PullRequestDetail): PullRequestExtras = PullRequestExtras(null, null)
    suspend fun enqueue(detail: PullRequestDetail) {}
    suspend fun dequeue(pr: PullRequest) {}
    suspend fun rerequestReview(pr: PullRequest, reviewer: Reviewer) {}
}

data class PullRequestDetailState(
    /** Kept while reloading, so the view does not flash. */
    val detail: PullRequestDetail? = null,
    /** Read after [detail]; null until then. */
    val extras: PullRequestExtras? = null,
    val loading: Boolean = true,
    val error: GitHubApiError? = null,
)

/** The pull request tab's state. Loads on creation; [refresh] reloads; changes reload after they succeed. */
class PullRequestDetailViewModel(scope: CoroutineScope, private val source: PullRequestDetailSource) {
    private val _state = MutableStateFlow(PullRequestDetailState())
    val state: StateFlow<PullRequestDetailState> = _state.asStateFlow()

    private val refreshes = MutableStateFlow(0)

    init {
        scope.launch { refreshes.collectLatest { load() } }
    }

    fun refresh() {
        refreshes.update { it + 1 }
    }

    suspend fun addComment(body: String): GitHubApiError? = withPullRequest { source.addComment(it, body.trim()) }

    suspend fun updateComment(commentId: String, body: String): GitHubApiError? = change { source.updateComment(commentId, body.trim()) }

    suspend fun deleteComment(commentId: String): GitHubApiError? = change { source.deleteComment(commentId) }

    /** Approving needs no text; GitHub refuses a review that requests changes or comments without any. */
    suspend fun submitReview(event: ReviewEvent, body: String): GitHubApiError? =
        withPullRequest { source.submitReview(it, event, body.trim()) }

    /** Adds the pull request to its base branch's merge queue. */
    suspend fun enqueue(): GitHubApiError? {
        val detail = _state.value.detail ?: return GitHubApiError.NotFound("Pull request not loaded")
        return change { source.enqueue(detail) }
    }

    suspend fun dequeue(): GitHubApiError? = withPullRequest { source.dequeue(it) }

    suspend fun rerequestReview(reviewer: Reviewer): GitHubApiError? = withPullRequest { source.rerequestReview(it, reviewer) }

    private suspend fun withPullRequest(action: suspend (PullRequest) -> Unit): GitHubApiError? {
        val pr = _state.value.detail?.pullRequest ?: return GitHubApiError.NotFound("Pull request not loaded")
        return change { action(pr) }
    }

    private suspend fun change(action: suspend () -> Unit): GitHubApiError? = try {
        action()
        refresh()
        null
    } catch (e: GitHubApiException) {
        e.error
    }

    private suspend fun load() {
        _state.update { it.copy(loading = true) }
        val detail = try {
            source.load()
        } catch (e: GitHubApiException) {
            _state.update { it.copy(loading = false, error = e.error) }
            return
        }
        _state.update { PullRequestDetailState(detail = detail, extras = it.extras, loading = false) }
        val extras = source.extras(detail)
        _state.update { if (it.detail === detail) it.copy(extras = extras) else it }
    }
}
