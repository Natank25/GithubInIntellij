package io.github.natank25.issues.graph

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.IssuesWithRelations
import io.github.natank25.issues.graph.IssueGraphTest.Companion.key
import io.github.natank25.issues.graph.IssueGraphTest.Companion.read
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class IssueGraphViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private fun <T> await(block: suspend () -> T) = runBlocking { withTimeout(5_000) { block() } }

    @Test
    fun `loads, lays out, and reads again only when closed issues are asked for`() {
        val reads = CopyOnWriteArrayList<Boolean>()
        val vm = IssueGraphViewModel(scope) { openOnly ->
            reads += openOnly
            IssuesWithRelations(listOf(read(1, sub = listOf(2)), read(2, parent = 1, blockedBy = listOf(3)), read(3), read(4)), truncated = true)
        }
        vm.refresh()
        val state = await { vm.state.first { it.graph != null && !it.loading } }
        assertTrue(state.truncated)
        assertEquals(listOf(key(1)), state.roots)
        assertEquals(setOf(key(1), key(2), key(3)), state.layout.boxes.keys)
        vm.setOptions { it.copy(showUnrelated = true) }
        await { vm.state.first { key(4) in it.layout.boxes } }
        vm.setOptions { it.copy(showSubIssues = false, showUnrelated = false) }
        await { vm.state.first { it.layout.boxes.keys == setOf(key(2), key(3)) } }
        assertEquals(listOf(true), reads)
        vm.setOptions { it.copy(openOnly = false) }
        await { vm.state.first { !it.options.openOnly && !it.loading && it.graph != null } }
        assertEquals(listOf(true, false), reads)
    }

    @Test
    fun `a server without sub-issues is told apart from other errors`() {
        val vm = IssueGraphViewModel(scope) {
            throw GitHubApiException(GitHubApiError.GraphQL(listOf("Field 'subIssues' doesn't exist on type 'Issue'")))
        }
        vm.refresh()
        assertTrue(await { vm.state.first { it.error != null } }.unsupported)
    }
}
