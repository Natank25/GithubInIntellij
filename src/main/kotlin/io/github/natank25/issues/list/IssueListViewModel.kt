package io.github.natank25.issues.list

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.Page
import io.github.natank25.search.SearchListState
import io.github.natank25.search.SearchListViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Runs one page of an issue search; `IssuesRepository.searchIssues` in production. */
fun interface IssueSearcher {
    suspend fun search(repo: RepoCoordinates, query: String, after: String?): Page<Issue>
}

typealias IssueListState = SearchListState<IssueFilter, Issue>

val IssueListState.issues: List<Issue> get() = items

/** The issue list's state: a [SearchListViewModel] over [SearchQueryBuilder]. */
class IssueListViewModel(
    scope: CoroutineScope,
    repository: Flow<RepoCoordinates?>,
    searcher: IssueSearcher,
    initialFilter: IssueFilter = IssueFilter(),
    debounce: Duration = 300.milliseconds,
) : SearchListViewModel<IssueFilter, Issue>(
    scope, repository, { repo, query, after -> searcher.search(repo, query, after) },
    SearchQueryBuilder::build, Issue::id, initialFilter, debounce,
)
