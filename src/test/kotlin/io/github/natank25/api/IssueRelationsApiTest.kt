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

    private fun related(n: Int, state: String = "OPEN", repo: String = "hello") =
        """{"id":"I_$n","number":$n,"title":"Issue $n","state":"$state","stateReason":null,"url":"u","repository":{"name":"$repo","owner":{"login":"octo"}}}"""

    @Test
    fun `issues with their relations, page by page, up to the limit`() = runBlocking {
        val page1 = """{"data":{"repository":{"issues":{"pageInfo":{"hasNextPage":true,"endCursor":"C1"},"nodes":[
            {"id":"I_3","number":3,"title":"Epic","state":"OPEN","stateReason":null,"url":"u","repository":{"name":"hello","owner":{"login":"octo"}},
             "parent":null,"subIssuesSummary":{"total":2,"completed":1},
             "subIssues":{"nodes":[${related(2)},${related(1, "CLOSED")}]},"blockedBy":{"nodes":[]},"blocking":{"nodes":[${related(7, repo = "docs")}]}}]}}}}"""
        val page2 = """{"data":{"repository":{"issues":{"pageInfo":{"hasNextPage":true,"endCursor":"C2"},"nodes":[
            {"id":"I_2","number":2,"title":"Part","state":"OPEN","stateReason":null,"url":"u","repository":{"name":"hello","owner":{"login":"octo"}},
             "parent":${related(3)},"subIssuesSummary":{"total":0,"completed":0},"subIssues":{"nodes":[]},"blockedBy":{"nodes":[]},"blocking":{"nodes":[]}}]}}}}"""
        val http = FakeHttpExecutor { request -> ok(if (request.variables["after"] == null) page1 else page2) }
        val api = IssueRelationsApi(testClient(http))
        val read = api.issuesWithRelations(repo, openOnly = true, limit = 2)
        assertTrue(read.truncated)
        assertEquals(listOf(3, 2), read.issues.map { it.issue.number })
        val epic = read.issues[0]
        assertEquals(listOf(2, 1), epic.subIssues.map { it.number })
        assertEquals(2 to 1, epic.subIssuesTotal to epic.subIssuesCompleted)
        assertEquals("docs", epic.blocking.single().repo.name)
        assertEquals(3, read.issues[1].parent?.number)
        val (first, second) = http.requests
        assertEquals("[\"OPEN\"]", first.variables["states"].toString())
        assertEquals("C1", second.variables["after"]!!.jsonPrimitive.content)
        assertTrue(first.query.contains("subIssues(first: 50)"))

        val last = FakeHttpExecutor { ok(page2.replace("\"hasNextPage\":true", "\"hasNextPage\":false")) }
        val all = IssueRelationsApi(testClient(last)).issuesWithRelations(repo, openOnly = false)
        assertEquals(null, last.requests.single().variables["states"])
        assertEquals(false, all.truncated)
        assertEquals(1, all.issues.size)
    }
}
