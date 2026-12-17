package io.github.natank25.api

import io.github.natank25.api.model.StackedPullRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestExtrasApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `the stack around a pull request, without forks' same-named branches`() = runBlocking {
        val http = FakeHttpExecutor {
            ok("""{"data":{"repository":{
              "below":{"nodes":[{"number":12,"title":"Base work","isDraft":false,"headRepository":{"nameWithOwner":"octo/hello"}},
                                {"number":13,"title":"Fork","isDraft":false,"headRepository":{"nameWithOwner":"mona/hello"}}]},
              "above":{"nodes":[{"number":15,"title":"Next","isDraft":true,"headRepository":{"nameWithOwner":"Octo/Hello"}}]}}}}""")
        }
        val stack = PullRequestExtrasApi(testClient(http)).stack(repo, "feature-a", "feature-b")
        val variables = http.requests.single().variables
        assertEquals("feature-a", variables["base"]!!.jsonPrimitive.content)
        assertEquals("feature-b", variables["head"]!!.jsonPrimitive.content)
        assertEquals(listOf(StackedPullRequest(12, "Base work", false)), stack.below)
        assertEquals(listOf(StackedPullRequest(15, "Next", true)), stack.above)
    }

    @Test
    fun `merge queue state`() = runBlocking {
        val http = FakeHttpExecutor {
            ok("""{"data":{"repository":{"pullRequest":{"isMergeQueueEnabled":true,"isInMergeQueue":true,"mergeQueueEntry":{"position":3,"state":"QUEUED"}}}}}""")
        }
        val queue = PullRequestExtrasApi(testClient(http)).mergeQueue(repo, 7)
        assertTrue(queue.enabled && queue.inQueue)
        assertEquals(3, queue.position)
        assertEquals("QUEUED", queue.state)
    }

    @Test
    fun `enqueue, dequeue and re-request keep the other requests`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"x":null}}""") }
        val api = PullRequestExtrasApi(testClient(http))
        api.enqueue("PR_7", "abc")
        api.dequeue("PR_7")
        api.rerequestReviews("PR_7", listOf("U_1"), emptyList())
        val (enqueue, dequeue, rerequest) = http.requests
        assertTrue(enqueue.query.contains("enqueuePullRequest("))
        assertEquals("abc", enqueue.variables["expectedHeadOid"]!!.jsonPrimitive.content)
        assertTrue(dequeue.query.contains("dequeuePullRequest("))
        assertEquals("PR_7", dequeue.variables["id"]!!.jsonPrimitive.content)
        assertTrue(rerequest.query.contains("union: true"))
        assertEquals("U_1", (rerequest.variables["userIds"] as JsonArray).single().jsonPrimitive.content)
    }
}
