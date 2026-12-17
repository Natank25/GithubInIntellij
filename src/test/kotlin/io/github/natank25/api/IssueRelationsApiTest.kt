package io.github.natank25.api

import io.github.natank25.api.model.IssueState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueRelationsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `parent, sub-issues with progress, and dependencies`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("issueRelations.json")) }
        val relations = IssueRelationsApi(testClient(http)).relations(repo, 10)
        assertEquals(10, http.requests.single().variables["number"]!!.jsonPrimitive.content.toInt())
        assertEquals("I_10", relations.issueId)
        assertEquals(1, relations.parent?.number)
        assertEquals(listOf(11, 5), relations.subIssues.map { it.number })
        assertEquals(RepoCoordinates(GitHubServer.GITHUB_COM, "mona", "tools"), relations.subIssues[1].repo)
        assertEquals(IssueState.CLOSED, relations.subIssues[0].state)
        assertEquals(3 to 1, relations.subIssuesTotal to relations.subIssuesCompleted)
        assertEquals(listOf(9), relations.blockedBy.map { it.number })
        assertTrue(relations.blocking.isEmpty())
    }

    @Test
    fun `adding and removing sub-issues and blockers`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"x":{"issue":{"id":"I_10"}}}}""") }
        val api = IssueRelationsApi(testClient(http))
        api.addSubIssue("I_10", "I_11")
        api.removeSubIssue("I_10", "I_11")
        api.addBlockedBy("I_10", "I_9")
        api.removeBlockedBy("I_10", "I_9")
        val (add, remove, block, unblock) = http.requests
        assertTrue(add.query.contains("addSubIssue("))
        assertEquals("I_11", add.variables["subIssueId"]!!.jsonPrimitive.content)
        assertTrue(remove.query.contains("removeSubIssue("))
        assertTrue(block.query.contains("addBlockedBy("))
        assertEquals("I_9", block.variables["blockingIssueId"]!!.jsonPrimitive.content)
        assertTrue(unblock.query.contains("removeBlockedBy("))
        assertEquals("I_10", unblock.variables["issueId"]!!.jsonPrimitive.content)
    }
}
