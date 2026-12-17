package io.github.natank25.releases

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Release
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ReleasesViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private fun release(id: Long, draft: Boolean = false) = Release(
        id = id, tag = "v$id", name = "", body = "", draft = draft, prerelease = false, createdAt = Instant.EPOCH,
        publishedAt = if (draft) null else Instant.EPOCH, url = "", author = null,
    )

    private class FakeSource(var releases: List<Release>) : ReleasesSource {
        var fail: GitHubApiError? = null
        override suspend fun releases() = releases
        override suspend fun publish(releaseId: Long) {
            fail?.let { throw GitHubApiException(it) }
            releases = releases.map { if (it.id == releaseId) it.copy(draft = false, publishedAt = Instant.EPOCH) else it }
        }
        override suspend fun delete(releaseId: Long) {
            releases = releases.filter { it.id != releaseId }
        }
    }

    private fun <T> await(block: suspend () -> T) = runBlocking { withTimeout(5_000) { block() } }

    @Test
    fun `selects the newest release and keeps the selection across reads`() {
        val source = FakeSource(listOf(release(3, draft = true), release(2)))
        val vm = ReleasesViewModel(scope, source)
        vm.refresh()
        assertEquals(3L, await { vm.state.first { it.loaded } }.selectedId)
        vm.select(2)
        source.releases = listOf(release(4)) + source.releases
        vm.refresh()
        await { vm.state.first { it.releases.size == 3 } }
        assertEquals(2L, vm.state.value.selected?.id)
    }

    @Test
    fun `publishing reads again, deleting drops the release, failures are reported`() {
        val source = FakeSource(listOf(release(3, draft = true), release(2)))
        val vm = ReleasesViewModel(scope, source)
        vm.refresh()
        await { vm.state.first { it.loaded } }
        vm.publish(3)
        await { vm.state.first { s -> s.releases.none { it.draft } } }
        vm.delete(3)
        await { vm.state.first { s -> s.releases.map { it.id } == listOf(2L) && s.selectedId == 2L } }

        source.releases = listOf(release(5, draft = true))
        source.fail = GitHubApiError.Network("offline")
        val failure = runBlocking {
            withTimeout(5_000) {
                val first = async { vm.failures.first() }
                yield()
                vm.publish(5)
                first.await()
            }
        }
        assertEquals(ReleaseAction.PUBLISH, failure.action)
    }

    @Test
    fun `a failed read shows the error`() {
        val vm = ReleasesViewModel(scope, object : ReleasesSource {
            override suspend fun releases(): List<Release> = throw GitHubApiException(GitHubApiError.Network("offline"))
            override suspend fun publish(releaseId: Long) = Unit
            override suspend fun delete(releaseId: Long) = Unit
        })
        vm.refresh()
        val state = await { vm.state.first { it.loaded } }
        assertEquals(GitHubApiError.Network("offline"), state.error)
        assertNull(state.selectedId)
    }
}
