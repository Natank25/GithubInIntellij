package io.github.natank25.search

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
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

/** Runs one page of a GitHub search for one repository. */
fun interface SearchPager<T> {
    suspend fun search(repo: RepoCoordinates, query: String, after: String?): Page<T>
}

/** A paged search list's state, for any filter type [F] and item type [T]. */
data class SearchListState<F, T>(
    /** Null when the project has no GitHub repository. */
    val repo: RepoCoordinates?,
    /** The filter the user set last; results may still be for an older one while a search is pending. */
    val filter: F,
    val items: List<T> = emptyList(),
    val totalCount: Int? = null,
    /** The first page is loading; [items] may still hold the previous results. */
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    /** Failure of the last first-page load (then [items] is empty) or of the last "load more". */
    val error: GitHubApiError? = null,
    /** The filter [items] were searched with; "load more" continues that search. */
    internal val loadedFilter: F? = null,
    internal val endCursor: String? = null,
    /** Increases with every first-page load, so late "load more" results for older queries are dropped. */
    internal val requestId: Long = 0,
)

/**
 * A paged GitHub search list. Reloads the first page whenever the repository or filter changes (debounced, so
 * typing does not fire a search per key) or [refresh] is called; [loadMore] appends the next page. [buildQuery]
 * turns the filter into search syntax; [idOf] removes duplicates when pages overlap.
 */
@OptIn(FlowPreview::class)
open class SearchListViewModel<F, T>(
    private val scope: CoroutineScope,
    repository: Flow<RepoCoordinates?>,
    private val pager: SearchPager<T>,
    private val buildQuery: (RepoCoordinates, F) -> String,
    /** The item's GitHub node ID, for removing duplicates and keeping the selection across reloads. */
    val idOf: (T) -> String,
    initialFilter: F,
    debounce: Duration = 300.milliseconds,
) {
    private val _state = MutableStateFlow(SearchListState<F, T>(repo = null, filter = initialFilter))
    val state: StateFlow<SearchListState<F, T>> = _state.asStateFlow()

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

    fun setFilter(newFilter: F) {
        filter.value = newFilter
        _state.update { it.copy(filter = newFilter) }
    }

    fun refresh() {
        refreshes.update { it + 1 }
    }

    /**
     * Reads the first page again in the background (live refresh): no loading state, the pages loaded since stay
     * after it, and a failure keeps the list as it is. Skipped while anything else loads; dropped if the
     * repository or filter changed meanwhile.
     */
    fun refreshQuietly() {
        val current = _state.value
        val repo = current.repo ?: return
        val loadedFilter = current.loadedFilter ?: return
        if (current.loading || current.loadingMore || loadMoreJob?.isActive == true || loadedFilter != filter.value) return
        scope.launch {
            val page = try {
                pager.search(repo, buildQuery(repo, loadedFilter), null)
            } catch (e: GitHubApiException) {
                return@launch
            }
            _state.update { s ->
                if (s.requestId != current.requestId || s.loading || s.loadingMore) return@update s
                val firstIds = page.items.map(idOf).toSet()
                // Pages loaded after the first stay; whatever left the first page and isn't later stays out.
                val later = s.items.drop(page.items.size).filter { idOf(it) !in firstIds }
                val morePages = s.items.size > page.items.size
                s.copy(
                    items = page.items + later,
                    totalCount = page.totalCount ?: s.totalCount,
                    hasMore = if (morePages) s.hasMore else page.hasNextPage,
                    endCursor = if (morePages) s.endCursor else page.endCursor,
                    error = null,
                )
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val repo = current.repo ?: return
        val loadedFilter = current.loadedFilter ?: return
        if (!current.hasMore || current.loading || current.loadingMore || loadMoreJob?.isActive == true) return
        _state.value = current.copy(loadingMore = true, error = null)
        loadMoreJob = scope.launch {
            try {
                val page = pager.search(repo, buildQuery(repo, loadedFilter), current.endCursor)
                _state.update { s ->
                    if (s.requestId != current.requestId) s
                    else s.copy(
                        items = (s.items + page.items).distinctBy(idOf),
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

    private suspend fun loadFirstPage(repo: RepoCoordinates?, filter: F) {
        loadMoreJob?.cancel()
        val requestId = _state.value.requestId + 1
        if (repo == null) {
            _state.value = SearchListState(repo = null, filter = this.filter.value, requestId = requestId)
            return
        }
        _state.update {
            it.copy(
                repo = repo,
                filter = this.filter.value,
                items = if (it.repo == repo) it.items else emptyList(),
                loading = true,
                loadingMore = false,
                error = null,
                requestId = requestId,
            )
        }
        val newState = try {
            val page = pager.search(repo, buildQuery(repo, filter), null)
            SearchListState(
                repo, this.filter.value, page.items, page.totalCount, hasMore = page.hasNextPage,
                loadedFilter = filter, endCursor = page.endCursor, requestId = requestId,
            )
        } catch (e: GitHubApiException) {
            SearchListState<F, T>(repo, this.filter.value, error = e.error, loadedFilter = filter, requestId = requestId)
        }
        _state.value = newState
    }
}
