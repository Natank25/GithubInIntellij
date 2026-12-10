package io.github.natank25.api

import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.Instant

class GitHubGraphQLClientTest {

    @Test
    fun `search decodes issues and drops pull requests`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("searchIssues.json")) }
        val page = IssuesApi(testClient(http)).searchIssues("repo:octo/hello is:issue")

        assertEquals(42, page.totalCount)
        assertTrue(page.hasNextPage)
        assertEquals("Y3Vyc29yOjI=", page.endCursor)
        assertEquals(listOf(17, 9), page.items.map { it.number })

        val first = page.items[0]
        assertEquals(IssueState.OPEN, first.state)
        assertEquals("octocat", first.author?.login)
        assertEquals(listOf("bug"), first.labels.map { it.name })
        assertEquals(listOf("hubot"), first.assignees.map { it.login })
        assertEquals("v1.0", first.milestone?.title)
        assertEquals(5, first.commentCount)
        assertEquals(Instant.parse("2026-11-02T09:15:00Z"), first.createdAt)

        val ghost = page.items[1]
        assertNull(ghost.author)
        assertEquals(IssueStateReason.NOT_PLANNED, ghost.stateReason)
    }

    @Test
    fun `request carries token, endpoint, variables and imported fragment`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("searchIssues.json")) }
        IssuesApi(testClient(http)).searchIssues("repo:octo/hello is:issue", first = 10, after = "abc")

        val request = http.requests.single()
        assertEquals("https://api.github.com/graphql", request.url)
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals("repo:octo/hello is:issue", request.variables["query"].toString().trim('"'))
        assertEquals("10", request.variables["first"].toString())
        assertEquals("\"abc\"", request.variables["after"].toString())
        assertTrue(request.query.contains("fragment IssueFields on Issue"))
        assertTrue("#import lines must not reach GitHub", !request.query.contains("#import"))
    }

    @Test
    fun `http 401 is Unauthorized`() {
        assertError(HttpResponse(401, emptyMap(), """{"message":"Bad credentials"}""")) {
            assertEquals(GitHubApiError.Unauthorized, it)
        }
    }

    @Test
    fun `http 403 with exhausted quota is RateLimited with reset time`() {
        val headers = mapOf("X-RateLimit-Remaining" to "0", "X-RateLimit-Reset" to "1800000000")
        assertError(HttpResponse(403, headers, """{"message":"API rate limit exceeded"}""")) {
            assertEquals(GitHubApiError.RateLimited(Instant.ofEpochSecond(1_800_000_000)), it)
        }
    }

    @Test
    fun `http 403 without rate limit is an Http error with GitHub's message`() {
        assertError(HttpResponse(403, emptyMap(), """{"message":"Resource not accessible by integration"}""")) {
            assertEquals(GitHubApiError.Http(403, "Resource not accessible by integration"), it)
        }
    }

    @Test
    fun `graphql RATE_LIMITED error is RateLimited`() {
        assertError(ok(fixture("rateLimited.json"))) { assertTrue(it is GitHubApiError.RateLimited) }
    }

    @Test
    fun `graphql NOT_FOUND error is NotFound`() {
        assertError(ok(fixture("repositoryNotVisible.json"))) {
            assertEquals(GitHubApiError.NotFound("Could not resolve to a Repository with the name 'octo/secret'."), it)
        }
    }

    @Test
    fun `other graphql errors keep their messages`() {
        val body = """{"errors":[{"message":"Field 'x' doesn't exist"},{"message":"second"}]}"""
        assertError(ok(body)) { assertEquals(GitHubApiError.GraphQL(listOf("Field 'x' doesn't exist", "second")), it) }
    }

    @Test
    fun `unreadable body is a Network error`() {
        assertError(ok("<html>proxy error</html>")) { assertTrue(it is GitHubApiError.Network) }
    }

    @Test
    fun `io failure is a Network error`() {
        val http = HttpExecutor { _, _, _ -> throw IOException("connection reset") }
        assertError(http) { assertEquals(GitHubApiError.Network("connection reset"), it) }
    }

    private fun assertError(response: HttpResponse, check: (GitHubApiError) -> Unit) =
        assertError(FakeHttpExecutor { response }, check)

    private fun assertError(http: HttpExecutor, check: (GitHubApiError) -> Unit) = runBlocking {
        try {
            IssuesApi(testClient(http)).searchIssues("repo:octo/hello")
            fail("Expected GitHubApiException")
        } catch (e: GitHubApiException) {
            check(e.error)
        }
    }
}
