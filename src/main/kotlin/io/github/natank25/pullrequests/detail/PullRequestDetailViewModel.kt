package io.github.natank25.pullrequests.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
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
}

data class PullRequestDetailState(
    /** Kept while reloading, so the view does not flash. */
    val detail: PullRequestDetail? = null,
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
        _state.value = try {
            PullRequestDetailState(detail = source.load(), loading = false)
        } catch (e: GitHubApiException) {
            _state.value.copy(loading = false, error = e.error)
        }
    }
}
