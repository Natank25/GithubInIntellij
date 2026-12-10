package io.github.natank25.issues.vcs

import io.github.natank25.api.FakeHttpExecutor
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.IssuesApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.ok
import io.github.natank25.api.testClient
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkedBranchApiTest {
    @Test
    fun `linked branch and issue summary requests`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            when {
                request.query.startsWith("mutation CreateLinkedBranch") -> ok("""{"data":{"createLinkedBranch":{"linkedBranch":{"id":"LB_1"}}}}""")
                request.query.startsWith("query IssueSummary") -> ok("""{"data":{"repository":{"issue":{"id":"I_1","number":17,"title":"T","state":"OPEN",
                    |"url":"u","createdAt":"2026-12-10T10:00:00Z","updatedAt":"2026-12-10T10:00:00Z"}}}}""".trimMargin())
                else -> error("unexpected")
            }
        }
        val api = IssuesApi(testClient(http))
        api.createLinkedBranch("I_1", "R_1", "abc123", "17-crash")
        assertEquals(
            Json.parseToJsonElement("""{"issueId":"I_1","repositoryId":"R_1","oid":"abc123","name":"17-crash"}"""),
            http.requests[0].variables,
        )
        assertEquals("T", api.issue(RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello"), 17).title)
    }
}
