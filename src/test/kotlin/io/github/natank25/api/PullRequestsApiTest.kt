package io.github.natank25.api

import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestsApiTest {
    private fun search() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("searchPullRequests.json")) }
        http to PullRequestsApi(testClient(http)).searchPullRequests("repo:octo/hello is:pr", after = "abc")
    }

    @Test
    fun `sends the query and paging variables`() {
        val (http, _) = search()
        val request = http.requests.single()
        assertTrue(request.query, request.query.contains("... on PullRequest"))
        assertEquals("repo:octo/hello is:pr", request.variables["query"]!!.jsonPrimitive.content)
        assertEquals("abc", request.variables["after"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parses pull requests and drops other search results`() {
        val (_, page) = search()
        assertEquals(listOf(7, 5, 3), page.items.map { it.number })
        assertEquals(42, page.totalCount)
        assertTrue(page.hasNextPage)
        assertEquals("Y3Vyc29yOjM=", page.endCursor)
    }

    @Test
    fun `an open draft from a fork, waiting for a required check`() {
        val pr = search().second.items[0]
        assertEquals(PullRequestState.OPEN, pr.state)
        assertTrue(pr.isDraft)
        assertEquals("contributor:dark-mode", pr.headLabel)
        assertEquals("main", pr.baseRefName)
        assertEquals(ReviewDecision.REVIEW_REQUIRED, pr.reviewDecision)
        assertEquals("EXPECTED is a required check that has not reported", ChecksState.PENDING, pr.checks)
        assertEquals(listOf("ui"), pr.labels.map { it.name })
        assertEquals(3, pr.commentCount)
    }

    @Test
    fun `a merged pull request from the same repository`() {
        val pr = search().second.items[1]
        assertEquals(PullRequestState.MERGED, pr.state)
        assertFalse(pr.isDraft)
        assertNull("no owner prefix for a branch in the same repository", pr.headOwner)
        assertEquals("fix-crash", pr.headLabel)
        assertEquals(ReviewDecision.APPROVED, pr.reviewDecision)
        assertEquals("ERROR counts as failing", ChecksState.FAILURE, pr.checks)
        assertEquals("v1.0", pr.milestone?.title)
        assertEquals(listOf("octo"), pr.assignees.map { it.login })
    }

    @Test
    fun `missing fields, a deleted author and unknown values do not fail the page`() {
        val pr = search().second.items[2]
        assertEquals(PullRequestState.CLOSED, pr.state)
        assertNull(pr.author)
        assertNull(pr.reviewDecision)
        assertNull(pr.checks)
        assertNull(pr.headOwner)
    }
}
