package io.github.natank25.api

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class IssuesApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `labels follow cursors across pages`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            when (request.variables["after"]) {
                JsonNull, null -> ok(fixture("labels-page1.json"))
                JsonPrimitive("c1") -> ok(fixture("labels-page2.json"))
                else -> error("Unexpected cursor ${request.variables["after"]}")
            }
        }
        val labels = IssuesApi(testClient(http)).labels(repo)

        assertEquals(listOf("bug", "enhancement"), labels.map { it.name })
        assertEquals(2, http.requests.size)
        assertEquals(JsonPrimitive("octo"), http.requests[0].variables["owner"])
        assertEquals(JsonPrimitive("hello"), http.requests[0].variables["name"])
    }

    @Test
    fun `missing repository is NotFound`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"repository":null}}""") }
        try {
            IssuesApi(testClient(http)).openMilestones(repo)
            fail("Expected GitHubApiException")
        } catch (e: GitHubApiException) {
            assertEquals(GitHubApiError.NotFound("Repository octo/hello not found"), e.error)
        }
    }

    @Test
    fun `fetchAll stops at the page limit`() = runBlocking {
        var calls = 0
        val result = IssuesApi.fetchAll(maxPages = 3) { after ->
            calls++
            ConnectionDto(listOf(after ?: "start"), PageInfoDto(hasNextPage = true, endCursor = "c$calls"))
        }
        assertEquals(3, calls)
        assertEquals(listOf("start", "c1", "c2"), result)
    }
}
