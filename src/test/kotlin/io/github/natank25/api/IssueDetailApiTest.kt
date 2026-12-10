package io.github.natank25.api

import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.TimelineItem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IssueDetailApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `issue detail reads the issue and the whole timeline`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            when (request.variables["after"]) {
                JsonNull, null -> ok(fixture("issueDetail-page1.json"))
                JsonPrimitive("t1") -> ok(fixture("issueDetail-page2.json"))
                else -> error("unexpected cursor")
            }
        }
        val detail = IssuesApi(testClient(http)).issueDetail(repo, 17)

        assertEquals(JsonPrimitive(17), http.requests[0].variables["number"])
        assertEquals(17, detail.issue.number)
        assertEquals("octocat", detail.issue.author?.login)
        assertEquals("Steps:\n1. Open settings\n2. Boom", detail.body)
        assertTrue(detail.viewerCanUpdate)

        val timeline = detail.timeline
        assertEquals(
            listOf("Labeled", "Assigned", "Comment", "Renamed", "CrossReferenced", "Closed"),
            timeline.map { it.javaClass.simpleName },
        )
        val labeled = timeline[0] as TimelineItem.Labeled
        assertEquals("bug", labeled.label.name)
        assertTrue(labeled.added)
        assertEquals("hubot", (timeline[1] as TimelineItem.Assigned).assignee?.login)
        val comment = (timeline[2] as TimelineItem.Comment).comment
        assertEquals("Can reproduce on #16 too.", comment.body)
        assertTrue(comment.viewerCanDelete)
        assertTrue(comment.lastEditedAt != null)
        assertNull("deleted actor", (timeline[3] as TimelineItem.Renamed).actor)
        val reference = timeline[4] as TimelineItem.CrossReferenced
        assertTrue(reference.willClose)
        assertEquals(TimelineItem.Reference("octo/hello", 21, "Fix settings crash", "https://github.com/octo/hello/pull/21", true), reference.source)
        assertEquals(IssueStateReason.COMPLETED, (timeline[5] as TimelineItem.Closed).stateReason)
    }

    @Test
    fun `missing issue is NotFound`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"repository":{"issue":null}}}""") }
        try {
            IssuesApi(testClient(http)).issueDetail(repo, 404)
            fail("Expected GitHubApiException")
        } catch (e: GitHubApiException) {
            assertEquals(GitHubApiError.NotFound("Issue #404 not found in octo/hello"), e.error)
        }
    }

    @Test
    fun `comment mutations send the right variables`() = runBlocking {
        val comment = """{"id":"IC_9","url":"u","body":"hi","createdAt":"2026-12-10T10:00:00Z","viewerCanUpdate":true,"viewerCanDelete":true,
            |"author":{"login":"me","avatarUrl":"a","url":"u"}}""".trimMargin()
        val http = FakeHttpExecutor { request ->
            when {
                request.query.startsWith("mutation AddComment") -> ok("""{"data":{"addComment":{"commentEdge":{"node":$comment}}}}""")
                request.query.startsWith("mutation UpdateComment") -> ok("""{"data":{"updateIssueComment":{"issueComment":$comment}}}""")
                request.query.startsWith("mutation DeleteComment") -> ok("""{"data":{"deleteIssueComment":{"clientMutationId":null}}}""")
                else -> error("unexpected ${request.query}")
            }
        }
        val api = IssuesApi(testClient(http))

        assertEquals("IC_9", api.addComment("I_1", "hi").id)
        assertEquals(JsonPrimitive("I_1"), http.requests[0].variables["subjectId"])
        assertEquals(JsonPrimitive("hi"), http.requests[0].variables["body"])

        api.updateComment("IC_9", "edited")
        assertEquals(JsonPrimitive("IC_9"), http.requests[1].variables["id"])
        assertEquals(JsonPrimitive("edited"), http.requests[1].variables["body"])

        api.deleteComment("IC_9")
        assertEquals(JsonPrimitive("IC_9"), http.requests[2].variables["id"])
    }
}
