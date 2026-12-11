package io.github.natank25.pullrequests.detail

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState
import kotlinx.coroutines.CoroutineScope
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

class PullRequestDetailViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private class FakeSource : PullRequestDetailSource {
        val loads = AtomicInteger()
        val reviews = mutableListOf<Pair<ReviewEvent, String>>()
        var failReview: GitHubApiError? = null
        var failLoad: GitHubApiError? = null

        override suspend fun load(): PullRequestDetail {
            loads.incrementAndGet()
            failLoad?.let { throw GitHubApiException(it) }
            return detail(title = "Load ${loads.get()}")
        }
        override suspend fun addComment(pr: PullRequest, body: String) = Unit
        override suspend fun updateComment(commentId: String, body: String) = Unit
        override suspend fun deleteComment(commentId: String) = Unit
        override suspend fun submitReview(pr: PullRequest, event: ReviewEvent, body: String) {
            failReview?.let { throw GitHubApiException(it) }
            reviews += event to body
        }
    }

    private fun loaded(vm: PullRequestDetailViewModel, title: String) = runBlocking {
        withTimeout(5_000) { vm.state.first { it.detail?.pullRequest?.title == title && !it.loading } }
    }

    @Test
    fun `loads on creation`() {
        val vm = PullRequestDetailViewModel(scope, FakeSource())
        assertNull(loaded(vm, "Load 1").error)
    }

    @Test
    fun `a submitted review is trimmed and reloads the pull request`() {
        val source = FakeSource()
        val vm = PullRequestDetailViewModel(scope, source)
        loaded(vm, "Load 1")
        val error = runBlocking { vm.submitReview(ReviewEvent.APPROVE, "  LGTM \n") }
        assertNull(error)
        assertEquals(listOf(ReviewEvent.APPROVE to "LGTM"), source.reviews)
        loaded(vm, "Load 2")
    }

    @Test
    fun `a refused review returns the error and does not reload`() {
        val source = FakeSource().apply { failReview = GitHubApiError.GraphQL(listOf("Can not approve your own pull request")) }
        val vm = PullRequestDetailViewModel(scope, source)
        loaded(vm, "Load 1")
        assertEquals(source.failReview, runBlocking { vm.submitReview(ReviewEvent.APPROVE, "") })
        assertEquals(1, source.loads.get())
    }

    @Test
    fun `a failed reload keeps the loaded pull request`() {
        val source = FakeSource()
        val vm = PullRequestDetailViewModel(scope, source)
        loaded(vm, "Load 1")
        source.failLoad = GitHubApiError.Network("offline")
        vm.refresh()
        val state = runBlocking { withTimeout(5_000) { vm.state.first { it.error != null } } }
        assertEquals("Load 1", state.detail?.pullRequest?.title)
    }

    companion object {
        fun detail(
            title: String = "Add dark mode",
            state: PullRequestState = PullRequestState.OPEN,
            isDraft: Boolean = false,
            mergeable: Mergeable = Mergeable.MERGEABLE,
            mergeStateStatus: String? = "CLEAN",
        ) = PullRequestDetail(
            pullRequest = PullRequest(
                id = "PR_7", number = 7, title = title, state = state, isDraft = isDraft, url = "https://github.com/octo/hello/pull/7",
                author = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, closedAt = null, mergedAt = null,
                baseRefName = "main", headRefName = "dark-mode", headOwner = null, labels = emptyList(), assignees = emptyList(),
                milestone = null, commentCount = 0, reviewDecision = null, checks = null,
            ),
            body = "", bodyLastEditedAt = null, viewerCanUpdate = true, viewerIsAuthor = false, headRefOid = "0".repeat(40), baseRefOid = "1".repeat(40),
            commitCount = 1, mergeable = mergeable, mergeStateStatus = mergeStateStatus, reviewers = emptyList(),
            closingIssues = emptyList(), checks = emptyList(), timeline = emptyList(),
        )
    }
}
