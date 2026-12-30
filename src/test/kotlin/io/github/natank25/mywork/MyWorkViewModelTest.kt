package io.github.natank25.mywork

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.model.MyWork
import io.github.natank25.api.model.WorkSection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MyWorkViewModelTest {
    private val enterprise = GitHubServer("ghe.example.invalid", "https://ghe.example.invalid", "https://ghe.example.invalid/api/graphql")
    private fun work(total: Int) = MyWork(WorkSection(emptyList(), total), WorkSection(emptyList(), 0), WorkSection(emptyList(), 0))

    @Test
    fun `reads the server's work, again on refresh, and from scratch for another server`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var reads = 0
        val servers = mutableListOf<GitHubServer>()
        // The enterprise read waits for this, so the test sees the new server's empty state before its answer.
        val enterpriseAnswers = CompletableDeferred<Unit>()
        val model = MyWorkViewModel(scope) { server ->
            servers += server
            if (server == enterprise) enterpriseAnswers.await()
            work(++reads)
        }
        try {
            model.setServer(GitHubServer.GITHUB_COM)
            withTimeout(5_000) { model.state.first { it.work?.reviewRequests?.total == 1 && !it.loading } }
            // A read shows its answer just before it ends, and refreshQuietly skips while one runs: ask until it reads.
            withTimeout(5_000) {
                while (model.state.value.work?.reviewRequests?.total != 2) {
                    model.refreshQuietly()
                    delay(10)
                }
            }
            model.setServer(enterprise)
            assertNull(model.state.value.work)
            enterpriseAnswers.complete(Unit)
            withTimeout(5_000) { model.state.first { it.work?.reviewRequests?.total == 3 } }
            assertEquals(listOf(GitHubServer.GITHUB_COM, GitHubServer.GITHUB_COM, enterprise), servers)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a failure keeps what was shown`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var fail = false
        val model = MyWorkViewModel(scope) { if (fail) throw GitHubApiException(GitHubApiError.Unauthorized) else work(4) }
        try {
            model.setServer(GitHubServer.GITHUB_COM)
            withTimeout(5_000) { model.state.first { it.work != null } }
            fail = true
            model.refresh()
            val state = withTimeout(5_000) { model.state.first { it.error != null } }
            assertEquals(GitHubApiError.Unauthorized, state.error)
            assertEquals(4, state.work?.reviewRequests?.total)
        } finally {
            scope.cancel()
        }
    }
}
