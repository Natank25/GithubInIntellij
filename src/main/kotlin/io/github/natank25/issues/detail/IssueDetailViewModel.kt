package io.github.natank25.issues.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.IssueRelations
import io.github.natank25.api.model.RelatedIssue
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    suspend fun updateIssue(issue: Issue, changes: IssueChanges)
    suspend fun closeIssue(issue: Issue, reason: CloseReason)
    suspend fun reopenIssue(issue: Issue)

    /** The issue's sub-issues and dependencies; null where the server doesn't have them. */
    suspend fun relations(): IssueRelations? = null
    suspend fun changeRelation(change: RelationChange, relations: IssueRelations) {}
}

/** A change to an issue's sub-issues or dependencies. */
sealed interface RelationChange {
    val other: RelatedIssue

    data class AddSubIssue(override val other: RelatedIssue) : RelationChange
    data class RemoveSubIssue(override val other: RelatedIssue) : RelationChange
    data class AddBlockedBy(override val other: RelatedIssue) : RelationChange
    data class RemoveBlockedBy(override val other: RelatedIssue) : RelationChange
}

data class IssueDetailState(
    /** Kept while reloading, so the view does not flash. */
    val detail: IssueDetail? = null,
    /** Null until read, or when the server has no sub-issues (older GitHub Enterprise). */
    val relations: IssueRelations? = null,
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

    /**
     * Changes the issue's fields. The view shows [optimistic]'s result at once; if GitHub refuses, it goes back
     * to the previous state. Either way it then reloads.
     */
    suspend fun edit(changes: IssueChanges, optimistic: (IssueDetail) -> IssueDetail = { it }): GitHubApiError? {
        val before = _state.value.detail ?: return GitHubApiError.NotFound("Issue not loaded")
        _state.update { it.copy(detail = optimistic(before)) }
        return try {
            source.updateIssue(before.issue, changes)
            refresh()
            null
        } catch (e: GitHubApiException) {
            _state.update { it.copy(detail = before) }
            refresh()
            e.error
        }
    }

    suspend fun close(reason: CloseReason): GitHubApiError? {
        val issue = _state.value.detail?.issue ?: return GitHubApiError.NotFound("Issue not loaded")
        return change { source.closeIssue(issue, reason) }
    }

    suspend fun reopen(): GitHubApiError? {
        val issue = _state.value.detail?.issue ?: return GitHubApiError.NotFound("Issue not loaded")
        return change { source.reopenIssue(issue) }
    }

    /** Adds or removes a sub-issue or a "blocked by" issue, then reloads. */
    suspend fun changeRelation(change: RelationChange): GitHubApiError? {
        val relations = _state.value.relations ?: return GitHubApiError.NotFound("Issue not loaded")
        return change { source.changeRelation(change, relations) }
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
            coroutineScope {
                val relations = async { loadRelations() }
                val detail = source.load()
                IssueDetailState(detail = detail, relations = relations.await(), loading = false)
            }
        } catch (e: GitHubApiException) {
            _state.value.copy(loading = false, error = e.error)
        }
    }

    /** Relations failing (an older server without sub-issues, a missing scope) leave the issue shown without them. */
    private suspend fun loadRelations(): IssueRelations? = try {
        source.relations()
    } catch (_: GitHubApiException) {
        null
    }
}
