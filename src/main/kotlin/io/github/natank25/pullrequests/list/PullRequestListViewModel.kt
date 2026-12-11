package io.github.natank25.pullrequests.list

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequest
import io.github.natank25.search.SearchListState
import io.github.natank25.search.SearchListViewModel
import io.github.natank25.search.SearchPager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

typealias PullRequestListState = SearchListState<PullRequestFilter, PullRequest>

/** The pull request list's state: a [SearchListViewModel] over [PullRequestQueryBuilder]. */
class PullRequestListViewModel(
    scope: CoroutineScope,
    repository: Flow<RepoCoordinates?>,
    pager: SearchPager<PullRequest>,
    initialFilter: PullRequestFilter = PullRequestFilter(),
    debounce: Duration = 300.milliseconds,
) : SearchListViewModel<PullRequestFilter, PullRequest>(
    scope, repository, pager, PullRequestQueryBuilder::build, PullRequest::id, initialFilter, debounce,
)
