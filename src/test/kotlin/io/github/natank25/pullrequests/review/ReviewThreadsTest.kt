package io.github.natank25.pullrequests.review

import io.github.natank25.api.FakeHttpExecutor
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.PullRequestsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.fixture
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.api.ok
import io.github.natank25.api.testClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewThreadsTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `parses threads with their comments`() = runBlocking {
        val threads = PullRequestsApi(testClient(FakeHttpExecutor { ok(fixture("reviewThreads.json")) })).reviewThreads(repo, 7)
        val first = threads[0]
        assertEquals("src/App.kt", first.path)
        assertEquals(12, first.line)
        assertEquals(10, first.startLine)
        assertEquals(DiffSide.RIGHT, first.side)
        assertEquals(listOf("Use a constant", "Done"), first.comments.map { it.body })
        assertTrue(first.comments[1].viewerCanUpdate)
        val second = threads[1]
        assertEquals(DiffSide.LEFT, second.side)
        assertNull(second.line)
        assertTrue(second.isResolved && second.isOutdated)
    }

    @Test
    fun `thread mutations send the thread or comment ID`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{}}""") }
        val api = PullRequestsApi(testClient(http))
        api.replyToThread("T_1", "Thanks")
        api.setThreadResolved("T_1", true)
        api.setThreadResolved("T_1", false)
        api.updateReviewComment("C_2", "Done, see abc123")
        api.deleteReviewComment("C_2")
        val r = http.requests
        assertTrue(r[0].query.contains("addPullRequestReviewThreadReply"))
        assertEquals("Thanks", r[0].variables["body"]!!.jsonPrimitive.content)
        assertTrue(r[1].query.contains("resolveReviewThread") && !r[1].query.contains("unresolve"))
        assertTrue(r[2].query.contains("unresolveReviewThread"))
        assertEquals("T_1", r[2].variables["threadId"]!!.jsonPrimitive.content)
        assertTrue(r[3].query.contains("updatePullRequestReviewComment"))
        assertEquals("C_2", r[4].variables["id"]!!.jsonPrimitive.content)
    }

    @Test
    fun `placement keeps the file's current threads, 0-based, base side first`() {
        fun thread(id: String, path: String, line: Int?, side: DiffSide, outdated: Boolean = false) =
            ReviewThread(id, path, line, null, side, false, outdated, true, false, true, emptyList())
        val threads = listOf(
            thread("a", "src/App.kt", 12, DiffSide.RIGHT),
            thread("b", "src/App.kt", 3, DiffSide.LEFT),
            thread("c", "src/App.kt", 1, DiffSide.RIGHT),
            thread("d", "src/Other.kt", 5, DiffSide.RIGHT),
            thread("e", "src/App.kt", null, DiffSide.RIGHT, outdated = true),
            thread("f", "src/App.kt", 7, DiffSide.RIGHT, outdated = true),
        )
        assertEquals(
            listOf(Triple("b", DiffSide.LEFT, 2), Triple("c", DiffSide.RIGHT, 0), Triple("a", DiffSide.RIGHT, 11)),
            ThreadPlacement.place(threads, "src/App.kt").map { Triple(it.thread.id, it.side, it.line) },
        )
        assertEquals(listOf("e", "f"), ThreadPlacement.outdated(threads, "src/App.kt").map { it.id })
    }
}
