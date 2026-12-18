package io.github.natank25.mywork

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.model.MyWork
import io.github.natank25.api.model.WorkSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
        val model = MyWorkViewModel(scope) { server -> servers += server; work(++reads) }
        try {
            model.setServer(GitHubServer.GITHUB_COM)
            withTimeout(5_000) { model.state.first { it.work?.reviewRequests?.total == 1 && !it.loading } }
            model.refreshQuietly()
            withTimeout(5_000) { model.state.first { it.work?.reviewRequests?.total == 2 } }
            model.setServer(enterprise)
            assertNull(model.state.value.work)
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
