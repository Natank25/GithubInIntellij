package io.github.natank25.pullrequests.review

import io.github.natank25.api.FakeHttpExecutor
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.PullRequestsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.fixture
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.NewReviewComment
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.api.ok
import io.github.natank25.api.testClient
import kotlinx.coroutines.runBlocking
import com.intellij.diff.util.Side
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertEquals("only the pending comment is marked", setOf("C_2"), first.pendingCommentIds)
        assertFalse("started by a submitted comment", first.isPending)
        val second = threads[1]
        assertEquals(DiffSide.LEFT, second.side)
        assertNull(second.line)
        assertTrue(second.isResolved && second.isOutdated)
        assertEquals("@@ -8,3 +8,4 @@\n a\n-b\n+c", first.diffHunk)
        assertEquals(4, second.originalLine)
        assertEquals(3, second.originalStartLine)
        assertNull("no comment, no hunk", second.diffHunk)
    }

    @Test
    fun `viewed files are the ones GitHub marks VIEWED, over all pages`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            if (request.variables["after"] is JsonNull) {
                ok("""{"data":{"repository":{"pullRequest":{"files":{"pageInfo":{"hasNextPage":true,"endCursor":"p1"},"nodes":[
                    {"path":"a.kt","viewerViewedState":"VIEWED"},{"path":"b.kt","viewerViewedState":"UNVIEWED"}]}}}}}""")
            } else {
                ok("""{"data":{"repository":{"pullRequest":{"files":{"pageInfo":{"hasNextPage":false,"endCursor":null},"nodes":[
                    {"path":"c.kt","viewerViewedState":"DISMISSED"},{"path":"d.kt","viewerViewedState":"VIEWED"}]}}}}}""")
            }
        }
        assertEquals(setOf("a.kt", "d.kt"), PullRequestsApi(testClient(http)).viewedFiles(repo, 7))
        assertEquals(2, http.requests.size)
    }

    @Test
    fun `marking a file viewed and not viewed`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{}}""") }
        val api = PullRequestsApi(testClient(http))
        api.setFileViewed("PR_1", "src/App.kt", true)
        api.setFileViewed("PR_1", "src/App.kt", false)
        assertTrue(http.requests[0].query.contains("markFileAsViewed") && !http.requests[0].query.contains("unmark"))
        assertTrue(http.requests[1].query.contains("unmarkFileAsViewed"))
        assertEquals("src/App.kt", http.requests[1].variables["path"]!!.jsonPrimitive.content)
        assertEquals("PR_1", http.requests[1].variables["pullRequestId"]!!.jsonPrimitive.content)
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
    fun `the pending review is the viewer's own`() = runBlocking {
        val api = PullRequestsApi(testClient(FakeHttpExecutor {
            ok("""{"data":{"repository":{"pullRequest":{"reviews":{"nodes":[
                {"id":"R_other","viewerDidAuthor":false,"comments":{"totalCount":1}},
                {"id":"R_mine","viewerDidAuthor":true,"comments":{"totalCount":3}}]}}}}}""")
        }))
        assertEquals(PendingReview("R_mine", 3), api.pendingReview(repo, 7))
        val none = PullRequestsApi(testClient(FakeHttpExecutor { ok("""{"data":{"repository":{"pullRequest":{"reviews":{"nodes":[]}}}}}""") }))
        assertNull(none.pendingReview(repo, 7))
    }

    @Test
    fun `new comments start a review, join it, or go alone`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"addPullRequestReview":{"pullRequestReview":{"id":"R_1","state":"PENDING"}}}}""") }
        val api = PullRequestsApi(testClient(http))
        val single = NewReviewComment("src/App.kt", 12, DiffSide.RIGHT, null, null, "Typo")
        val multi = NewReviewComment("src/App.kt", 12, DiffSide.LEFT, 10, DiffSide.LEFT, "Why?")
        assertEquals("R_1", api.startReview("PR_7", "abc", multi))
        api.addSingleComment("PR_7", "abc", single)
        api.addReviewThread("R_1", single)
        api.submitPendingReview("R_1", ReviewEvent.REQUEST_CHANGES, " ")
        api.deleteReview("R_1")
        val (start, alone, thread, submit, delete) = http.requests

        assertTrue(start.query.contains("addPullRequestReview"))
        assertEquals("abc", start.variables["commitOID"]!!.jsonPrimitive.content)
        assertEquals("a review without an event stays pending", JsonNull, start.variables["event"])
        val draft = start.variables["threads"]!!.jsonArray.single().jsonObject
        assertEquals(12, draft["line"]!!.jsonPrimitive.int)
        assertEquals("LEFT", draft["side"]!!.jsonPrimitive.content)
        assertEquals(10, draft["startLine"]!!.jsonPrimitive.int)
        assertEquals("LEFT", draft["startSide"]!!.jsonPrimitive.content)

        assertEquals("COMMENT", alone.variables["event"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, alone.variables["threads"]!!.jsonArray.single().jsonObject["startLine"])

        assertTrue(thread.query.contains("addPullRequestReviewThread"))
        assertEquals("R_1", thread.variables["reviewId"]!!.jsonPrimitive.content)
        assertEquals("RIGHT", thread.variables["side"]!!.jsonPrimitive.content)
        assertEquals("Typo", thread.variables["body"]!!.jsonPrimitive.content)

        assertTrue(submit.query.contains("submitPullRequestReview"))
        assertEquals("REQUEST_CHANGES", submit.variables["event"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, submit.variables["body"])
        assertTrue(delete.query.contains("deletePullRequestReview"))
    }

    @Test
    fun `a draft becomes a comment with 1-based lines, a range only when it spans lines`() {
        val single = NewCommentDraft("src/App.kt", DiffSide.RIGHT, 4, null).toComment("  Typo ")
        assertEquals(NewReviewComment("src/App.kt", 5, DiffSide.RIGHT, null, null, "Typo"), single)
        val range = NewCommentDraft("src/App.kt", DiffSide.LEFT, 4, 2).toComment("Why?")
        assertEquals(NewReviewComment("src/App.kt", 5, DiffSide.LEFT, 3, DiffSide.LEFT, "Why?"), range)
    }

    @Test
    fun `comments go on changed lines and three lines of context around them`() {
        // Lines 5-6 of the base became 5-7 of the head; line 20 of the head was added.
        val lines = CommentableLines.of(listOf(CommentableLines.Change(5, 7, 5, 8), CommentableLines.Change(18, 18, 20, 21)))
        assertEquals((2..9).toList(), (0..30).filter { lines.contains(Side.LEFT, it) }.filter { it < 15 })
        assertEquals((2..10).toList() + (17..23).toList(), (0..30).filter { lines.contains(Side.RIGHT, it) })
        assertTrue("context around an addition on the base side", lines.contains(Side.LEFT, 16))
        assertFalse(lines.contains(Side.LEFT, 1))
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
