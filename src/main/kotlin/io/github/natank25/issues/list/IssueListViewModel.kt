package io.github.natank25.issues.list

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.Page
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Runs one page of an issue search; `IssuesRepository.searchIssues` in production. */
fun interface IssueSearcher {
    suspend fun search(repo: RepoCoordinates, query: String, after: String?): Page<Issue>
}

data class IssueListState(
    /** Null when the project has no GitHub repository. */
    val repo: RepoCoordinates?,
    /** The filter the user set last; results may still be for an older one while a search is pending. */
    val filter: IssueFilter,
    val issues: List<Issue> = emptyList(),
    val totalCount: Int? = null,
    /** The first page is loading; [issues] may still hold the previous results. */
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    /** Failure of the last first-page load (then [issues] is empty) or of the last "load more". */
    val error: GitHubApiError? = null,
    /** The filter [issues] were searched with; "load more" continues that search. */
    internal val loadedFilter: IssueFilter? = null,
    internal val endCursor: String? = null,
    /** Increases with every first-page load, so late "load more" results for older queries are dropped. */
    internal val requestId: Long = 0,
)

/**
 * The issue list's state. Reloads the first page whenever the repository or filter changes (debounced, so typing
 * does not fire a search per key) or [refresh] is called; [loadMore] appends the next page.
 */
@OptIn(FlowPreview::class)
class IssueListViewModel(
    private val scope: CoroutineScope,
    repository: Flow<RepoCoordinates?>,
    private val searcher: IssueSearcher,
    initialFilter: IssueFilter = IssueFilter(),
    debounce: Duration = 300.milliseconds,
) {
    private val _state = MutableStateFlow(IssueListState(repo = null, filter = initialFilter))
    val state: StateFlow<IssueListState> = _state.asStateFlow()

    private val filter = MutableStateFlow(initialFilter)
    private val refreshes = MutableStateFlow(0)

    @Volatile
    private var loadMoreJob: Job? = null

    init {
        scope.launch {
            combine(repository.distinctUntilChanged(), filter, refreshes) { repo, filter, _ -> repo to filter }
                .debounce(debounce)
                .collectLatest { (repo, filter) -> loadFirstPage(repo, filter) }
        }
    }

    fun setFilter(newFilter: IssueFilter) {
        filter.value = newFilter
        _state.update { it.copy(filter = newFilter) }
    }

    fun refresh() {
        refreshes.update { it + 1 }
    }

    fun loadMore() {
        val current = _state.value
        val repo = current.repo ?: return
        val loadedFilter = current.loadedFilter ?: return
        if (!current.hasMore || current.loading || current.loadingMore || loadMoreJob?.isActive == true) return
        _state.value = current.copy(loadingMore = true, error = null)
        loadMoreJob = scope.launch {
            val query = SearchQueryBuilder.build(repo, loadedFilter)
            try {
                val page = searcher.search(repo, query, current.endCursor)
                _state.update { s ->
                    if (s.requestId != current.requestId) s
                    else s.copy(
                        issues = (s.issues + page.items).distinctBy { it.id },
                        totalCount = page.totalCount ?: s.totalCount,
                        hasMore = page.hasNextPage,
                        endCursor = page.endCursor,
                        loadingMore = false,
                    )
                }
            } catch (e: GitHubApiException) {
                _state.update { s -> if (s.requestId != current.requestId) s else s.copy(loadingMore = false, error = e.error) }
            }
        }
    }

    private suspend fun loadFirstPage(repo: RepoCoordinates?, filter: IssueFilter) {
        loadMoreJob?.cancel()
        val requestId = _state.value.requestId + 1
        if (repo == null) {
            _state.value = IssueListState(repo = null, filter = this.filter.value, requestId = requestId)
            return
        }
        _state.update {
            it.copy(
                repo = repo,
                filter = this.filter.value,
                issues = if (it.repo == repo) it.issues else emptyList(),
                loading = true,
                loadingMore = false,
                error = null,
                requestId = requestId,
            )
        }
        val newState = try {
            val page = searcher.search(repo, SearchQueryBuilder.build(repo, filter), null)
            IssueListState(
                repo, this.filter.value, page.items, page.totalCount, hasMore = page.hasNextPage,
                loadedFilter = filter, endCursor = page.endCursor, requestId = requestId,
            )
        } catch (e: GitHubApiException) {
            IssueListState(repo, this.filter.value, error = e.error, loadedFilter = filter, requestId = requestId)
        }
        _state.value = newState
    }
}
