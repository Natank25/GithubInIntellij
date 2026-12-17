package io.github.natank25.issues.list

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.Page
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Collections
import kotlin.time.Duration

class IssueListViewModelTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val repoFlow = MutableStateFlow<RepoCoordinates?>(repo)
    private val calls: MutableList<Pair<String, String?>> = Collections.synchronizedList(mutableListOf())

    @After
    fun tearDown() = scope.cancel()

    private fun issue(n: Int) = Issue(
        "I_$n", n, "Issue $n", IssueState.OPEN, null, "https://github.com/octo/hello/issues/$n", null,
        Instant.EPOCH, Instant.EPOCH, null, emptyList(), emptyList(), null, 0,
    )

    /** Pages of two issues: the first page is 1-2, then 3-4, then the last page 5. */
    private val pagedSearcher = IssueSearcher { _, query, after ->
        calls += query to after
        when (after) {
            null -> Page(listOf(issue(1), issue(2)), 5, true, "c1")
            "c1" -> Page(listOf(issue(3), issue(4)), 5, true, "c2")
            else -> Page(listOf(issue(5)), 5, false, null)
        }
    }

    private fun viewModel(searcher: IssueSearcher = pagedSearcher) =
        IssueListViewModel(scope, repoFlow, searcher, debounce = Duration.ZERO)

    private fun IssueListViewModel.await(predicate: (IssueListState) -> Boolean): IssueListState =
        runBlocking { withTimeout(5_000) { state.first(predicate) } }

    @Test
    fun `loads the first page, then more pages until the end`() {
        val vm = viewModel()
        var state = vm.await { it.issues.size == 2 && !it.loading }
        assertEquals(5, state.totalCount)
        assertTrue(state.hasMore)

        vm.loadMore()
        state = vm.await { it.issues.size == 4 && !it.loadingMore }
        vm.loadMore()
        state = vm.await { it.issues.size == 5 && !it.loadingMore }
        assertFalse(state.hasMore)
        assertEquals((1..5).toList(), state.issues.map { it.number })

        vm.loadMore() // nothing left: no request
        assertEquals(listOf(null, "c1", "c2"), calls.map { it.second })
    }

    @Test
    fun `filter change searches again from the first page`() {
        val vm = viewModel()
        vm.await { it.issues.size == 2 && !it.loading }
        vm.setFilter(IssueFilter(state = StateFilter.CLOSED))
        vm.await { it.loadedFilter?.state == StateFilter.CLOSED && !it.loading }
        val (query, after) = calls.last()
        assertTrue(query, query.contains("is:closed"))
        assertNull(after)
    }

    @Test
    fun `refresh reloads the first page`() {
        val vm = viewModel()
        vm.await { it.issues.size == 2 && !it.loading }
        val before = calls.size
        vm.refresh()
        vm.await { calls.size > before && !it.loading }
        assertNull(calls.last().second)
    }

    @Test
    fun `no repository gives an empty state without searching`() {
        repoFlow.value = null
        val vm = viewModel()
        val state = vm.await { it.requestId > 0 }
        assertNull(state.repo)
        assertTrue(state.issues.isEmpty())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun `first page error clears the list and keeps the error`() {
        val vm = viewModel { _, _, _ -> throw GitHubApiException(GitHubApiError.Unauthorized) }
        val state = vm.await { it.error != null }
        assertEquals(GitHubApiError.Unauthorized, state.error)
        assertTrue(state.issues.isEmpty())
        assertFalse(state.loading)
    }

    @Test
    fun `load more error keeps the loaded issues`() {
        val vm = viewModel { _, _, after ->
            if (after == null) Page(listOf(issue(1)), 3, true, "c1")
            else throw GitHubApiException(GitHubApiError.Network("offline"))
        }
        vm.await { it.issues.size == 1 && !it.loading }
        vm.loadMore()
        val state = vm.await { it.error != null }
        assertEquals(listOf(1), state.issues.map { it.number })
        assertFalse(state.loadingMore)
    }

    @Test
    fun `late load more results for an older search are dropped`() {
        val secondPage = CompletableDeferred<Page<Issue>>()
        val vm = viewModel { _, query, after ->
            when {
                after == null && "is:closed" in query -> Page(listOf(issue(10)), 1, false, null)
                after == null -> Page(listOf(issue(1)), 2, true, "c1")
                else -> secondPage.await()
            }
        }
        vm.await { it.issues.size == 1 && !it.loading }
        vm.loadMore()
        vm.await { it.loadingMore }
        vm.setFilter(IssueFilter(state = StateFilter.CLOSED))
        vm.await { it.issues.map(Issue::number) == listOf(10) && !it.loading }
        secondPage.complete(Page(listOf(issue(2)), 2, false, null))
        Thread.sleep(100)
        assertEquals(listOf(10), vm.state.value.issues.map { it.number })
    }

    @Test
    fun `a quiet refresh renews the first page and keeps the pages loaded after it`() {
        var first = listOf(issue(1), issue(2))
        val vm = viewModel(IssueSearcher { _, query, after ->
            calls += query to after
            when (after) {
                null -> Page(first, 5, true, "c1")
                else -> Page(listOf(issue(3), issue(4)), 5, true, "c2")
            }
        })
        vm.await { it.issues.size == 2 && !it.loading }
        vm.loadMore()
        vm.await { it.issues.size == 4 && !it.loadingMore }
        first = listOf(issue(6), issue(2))
        vm.refreshQuietly()
        val state = vm.await { it.issues.firstOrNull()?.number == 6 }
        assertEquals(listOf(6, 2, 3, 4), state.issues.map { it.number })
        assertFalse(state.loading)
        assertEquals("continues after the pages it had", "c2", state.endCursor)
    }
}
