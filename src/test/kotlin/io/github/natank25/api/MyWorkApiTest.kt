package io.github.natank25.api

import io.github.natank25.api.model.WorkItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MyWorkApiTest {
    @Test
    fun `three searches in one request, with each item's repository`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("myWork.json")) }
        val work = MyWorkApi(testClient(http)).myWork()
        val variables = http.requests.single().variables
        assertEquals("is:open is:pr review-requested:@me archived:false sort:updated-desc", variables["reviewQuery"]!!.jsonPrimitive.content)
        assertEquals("is:open is:pr author:@me archived:false sort:updated-desc", variables["authoredQuery"]!!.jsonPrimitive.content)
        assertEquals("is:open is:issue assignee:@me archived:false sort:updated-desc", variables["assignedQuery"]!!.jsonPrimitive.content)
        assertEquals("50", variables["first"]!!.jsonPrimitive.content)

        val review = work.reviewRequests.items.single() as WorkItem.PullRequestItem
        assertEquals(73, work.reviewRequests.total)
        assertEquals(RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello"), review.repo)
        assertEquals(7, review.number)
        assertTrue(review.pullRequest.isDraft)
        assertTrue(work.authored.items.isEmpty())
        val assigned = work.assigned.items.single() as WorkItem.IssueItem
        assertEquals(RepoCoordinates(GitHubServer.GITHUB_COM, "mona", "tools"), assigned.repo)
        assertEquals(1, work.assigned.total)
    }
}
