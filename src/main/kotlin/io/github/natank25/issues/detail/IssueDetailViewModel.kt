package io.github.natank25.issues.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueDetail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Reads and changes one issue; `IssuesRepository` in production. */
interface IssueDetailSource {
    suspend fun load(): IssueDetail
    suspend fun addComment(issue: Issue, body: String)
    suspend fun updateComment(commentId: String, body: String)
    suspend fun deleteComment(commentId: String)
}

data class IssueDetailState(
    /** Kept while reloading, so the view does not flash. */
    val detail: IssueDetail? = null,
    val loading: Boolean = true,
    val error: GitHubApiError? = null,
)

/** The issue view's state. Loads on creation; [refresh] reloads; changes reload after they succeed. */
class IssueDetailViewModel(private val scope: CoroutineScope, private val source: IssueDetailSource) {
    private val _state = MutableStateFlow(IssueDetailState())
    val state: StateFlow<IssueDetailState> = _state.asStateFlow()

    private val refreshes = MutableStateFlow(0)

    init {
        // collectLatest: a refresh while loading cancels the older load.
        scope.launch { refreshes.collectLatest { load() } }
    }

    fun refresh() {
        refreshes.update { it + 1 }
    }

    /** Posts a comment; returns the failure, or null on success. */
    suspend fun addComment(body: String): GitHubApiError? {
        val issue = _state.value.detail?.issue ?: return GitHubApiError.NotFound("Issue not loaded")
        return change { source.addComment(issue, body.trim()) }
    }

    suspend fun updateComment(commentId: String, body: String): GitHubApiError? = change { source.updateComment(commentId, body.trim()) }

    suspend fun deleteComment(commentId: String): GitHubApiError? = change { source.deleteComment(commentId) }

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
            IssueDetailState(detail = source.load(), loading = false)
        } catch (e: GitHubApiException) {
            _state.value.copy(loading = false, error = e.error)
        }
    }
}
