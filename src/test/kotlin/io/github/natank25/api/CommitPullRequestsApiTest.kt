package io.github.natank25.api

import io.github.natank25.api.model.CommitPullRequest
import io.github.natank25.api.model.PullRequestState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CommitPullRequestsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private val a = "1".repeat(40)
    private val b = "2".repeat(40)
    private val unknown = "3".repeat(40)

    @Test
    fun `pull requests of a batch of commits`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("commitPullRequests.json")) }
        val found = CommitPullRequestsApi(testClient(http)).pullRequests(repo, listOf(a, b, unknown))
        val variables = http.requests.single().variables
        assertTrue(http.requests.single().query.contains("c24: object(oid: \$o24)"))
        assertEquals(listOf(a, b, unknown, a), (0..3).map { variables["o$it"]!!.jsonPrimitive.content })
        assertEquals(a, variables["o24"]!!.jsonPrimitive.content)
        // The first merged pull request; none for b; the unknown commit is left out.
        assertEquals(
            mapOf(a to CommitPullRequestsApi.Found(CommitPullRequest(12, "Add dark theme", PullRequestState.MERGED)), b to CommitPullRequestsApi.Found(null)),
            found,
        )
    }

    @Test
    fun `an open pull request when none merged it`() {
        val pr = CommitPullRequestsApi.pick(listOf(
            CommitPullRequestDto(3, "Closed", "CLOSED"),
            CommitPullRequestDto(4, "Open", "OPEN"),
        ))
        assertEquals(CommitPullRequest(4, "Open", PullRequestState.OPEN), pr)
        assertEquals(3, CommitPullRequestsApi.pick(listOf(CommitPullRequestDto(3, "Closed", "CLOSED")))?.number)
        assertEquals(null, CommitPullRequestsApi.pick(emptyList()))
    }
}
