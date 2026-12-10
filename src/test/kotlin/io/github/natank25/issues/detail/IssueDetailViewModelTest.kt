package io.github.natank25.issues.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.IssueState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class IssueDetailViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loads = AtomicInteger()
    private val posted = mutableListOf<String>()

    @Volatile
    private var failLoads = false

    @After
    fun tearDown() = scope.cancel()

    private fun detail(version: Int) = IssueDetail(
        Issue("I_1", 1, "Title v$version", IssueState.OPEN, null, "u", null, Instant.EPOCH, Instant.EPOCH, null,
            emptyList(), emptyList(), null, 0),
        "body", null, true, emptyList(),
    )

    private val source = object : IssueDetailSource {
        override suspend fun load(): IssueDetail {
            if (failLoads) throw GitHubApiException(GitHubApiError.Network("offline"))
            return detail(loads.incrementAndGet())
        }
        override suspend fun addComment(issue: Issue, body: String) {
            if (body == "fail") throw GitHubApiException(GitHubApiError.Unauthorized)
            posted += body
        }
        override suspend fun updateComment(commentId: String, body: String) = Unit
        override suspend fun deleteComment(commentId: String) = Unit
        override suspend fun updateIssue(issue: Issue, changes: IssueChanges) {
            updateGate?.await()
            if (changes.title == "rejected") throw GitHubApiException(GitHubApiError.Http(422, "nope"))
        }
        override suspend fun closeIssue(issue: Issue, reason: CloseReason) {
            closedWith = reason
        }
        override suspend fun reopenIssue(issue: Issue) = Unit
    }

    @Volatile
    private var updateGate: CompletableDeferred<Unit>? = null

    @Volatile
    private var closedWith: CloseReason? = null

    private fun IssueDetailViewModel.await(predicate: (IssueDetailState) -> Boolean) =
        runBlocking { withTimeout(5_000) { state.first(predicate) } }

    @Test
    fun `loads on creation`() {
        val vm = IssueDetailViewModel(scope, source)
        val state = vm.await { !it.loading && it.detail != null }
        assertEquals("Title v1", state.detail?.issue?.title)
    }

    @Test
    fun `posting a comment trims it and reloads`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        assertNull(runBlocking { vm.addComment("  hello  ") })
        assertEquals(listOf("hello"), posted)
        vm.await { it.detail?.issue?.title == "Title v2" && !it.loading }
    }

    @Test
    fun `failed comment returns the error and keeps the issue`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        assertEquals(GitHubApiError.Unauthorized, runBlocking { vm.addComment("fail") })
        assertEquals("Title v1", vm.state.value.detail?.issue?.title)
    }

    @Test
    fun `failed reload keeps the loaded issue and reports the error`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        failLoads = true
        vm.refresh()
        val state = vm.await { it.error != null }
        assertEquals("Title v1", state.detail?.issue?.title)
        assertEquals(GitHubApiError.Network("offline"), state.error)
    }

    @Test
    fun `edit shows the change at once, then reloads`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        updateGate = CompletableDeferred()
        val result = scope.async { vm.edit(IssueChanges(title = "Renamed")) { it.copy(issue = it.issue.copy(title = "Renamed")) } }
        vm.await { it.detail?.issue?.title == "Renamed" } // before GitHub answered
        updateGate!!.complete(Unit)
        assertNull(runBlocking { result.await() })
        vm.await { it.detail?.issue?.title == "Title v2" && !it.loading }
    }

    @Test
    fun `rejected edit goes back to the previous state`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        val error = runBlocking { vm.edit(IssueChanges(title = "rejected")) { it.copy(issue = it.issue.copy(title = "rejected")) } }
        assertEquals(GitHubApiError.Http(422, "nope"), error)
        val state = vm.await { !it.loading && it.detail?.issue?.title != "rejected" }
        assertEquals(false, state.detail?.issue?.title == "rejected")
    }

    @Test
    fun `close passes the reason`() {
        val vm = IssueDetailViewModel(scope, source)
        vm.await { it.detail != null && !it.loading }
        assertNull(runBlocking { vm.close(CloseReason.NOT_PLANNED) })
        assertEquals(CloseReason.NOT_PLANNED, closedWith)
    }
}
