package io.github.natank25.api

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SubjectsApiTest {
    @Test
    fun `states and events of a batch of issues and pull requests in one repository`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("subjects.json")) }
        val read = SubjectsApi(testClient(http)).subjects("octo/hello", listOf(3, 7, 8, 12, 40, 41, 98, 99))
        val request = http.requests.single()
        assertTrue(request.query.contains("s24: issueOrPullRequest(number: \$n24)"))
        assertTrue("the shared fragment", request.query.contains("fragment PullRequestEvent on PullRequestTimelineItems"))
        assertEquals("octo", request.variables["owner"]!!.jsonPrimitive.content)
        assertEquals("hello", request.variables["name"]!!.jsonPrimitive.content)
        assertEquals("unused numbers repeat the first", "3", request.variables["n24"]!!.jsonPrimitive.content)
        assertEquals("no comment text for the list", "false", request.variables["bodies"]!!.jsonPrimitive.content)
        assertEquals("octocat", read.viewer)
        assertEquals(
            mapOf(3 to SubjectState.OPEN, 7 to SubjectState.NOT_PLANNED, 8 to SubjectState.CLOSED, 12 to SubjectState.MERGED,
                40 to SubjectState.DRAFT, 41 to SubjectState.CLOSED, 99 to SubjectState.OPEN),
            read.subjects.mapValues { it.value.state },
        )
        val pr = read.subjects.getValue(99)
        assertEquals(14, pr.totalEvents)
        assertEquals(
            "newest first; one author's commits as one; pending reviews and other types left out",
            listOf(
                ThreadEvent(ThreadEventKind.MENTIONED, Instant.parse("2026-12-30T20:17:00Z"), "alice", reference = 5, referenceRepository = "octo/web", referenceTitle = "Login flow"),
                ThreadEvent(ThreadEventKind.MENTIONED, Instant.parse("2026-12-30T20:14:00Z"), "alice", reference = 189, referenceRepository = "octo/hello", referenceTitle = "Session store"),
                ThreadEvent(ThreadEventKind.CHANGES_REQUESTED, Instant.parse("2026-12-30T19:30:00Z"), "frank", excerpt = "The callback URL should come from the settings."),
                ThreadEvent(ThreadEventKind.COMMITS, Instant.parse("2026-12-30T19:07:00Z"), "eve", count = 3),
                ThreadEvent(ThreadEventKind.REVIEW_REQUESTED, Instant.parse("2026-12-30T18:00:00Z"), "eve", target = "octocat"),
            ),
            pr.events,
        )
    }

    @Test
    fun `errors that come with data leave only their parts out`() = runBlocking {
        val body = """{"data":{"viewer":{"login":"octocat"},"repository":{"s0":{"__typename":"Issue","number":3,"state":"OPEN"},"s1":null}},
            "errors":[{"type":"NOT_FOUND","path":["repository","s1"],"message":"Could not resolve to an issue or pull request with the number of 4."}]}"""
        val read = SubjectsApi(testClient(FakeHttpExecutor { ok(body) })).subjects("octo/hello", listOf(3, 4))
        assertEquals(mapOf(3 to SubjectState.OPEN), read.subjects.mapValues { it.value.state })
    }

    @Test
    fun `one thread is read with its comment text`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("subjects.json")) }
        val (viewer, info) = SubjectsApi(testClient(http)).thread("octo/hello", 3)
        val request = http.requests.single()
        assertEquals("true", request.variables["bodies"]!!.jsonPrimitive.content)
        assertEquals("3", request.variables["number"]!!.jsonPrimitive.content)
        assertEquals("octocat", viewer)
        assertEquals(SubjectState.OPEN, info!!.state)
    }

    @Test
    fun `a duplicate is shown as not planned, and long excerpts are cut`() {
        assertEquals(SubjectState.NOT_PLANNED, SubjectsApi.stateOf(SubjectNodeDto("Issue", 1, "CLOSED", "DUPLICATE")))
        assertNull(SubjectsApi.stateOf(SubjectNodeDto("Discussion", 1, "OPEN")))
        assertNull(SubjectsApi.excerptOf("> only a quote\n\n"))
        val long = SubjectsApi.excerptOf("x".repeat(500))!!
        assertTrue(long.length <= 140 && long.endsWith("…"))
    }

    @Test
    fun `a CI notification's result from its title, and security alerts' kind`() {
        assertEquals(RunState.FAILURE, NotificationsApi.runStateOf("Build workflow run failed for main branch"))
        assertEquals(RunState.SUCCESS, NotificationsApi.runStateOf("Release workflow run succeeded for v2 branch"))
        assertEquals(RunState.CANCELLED, NotificationsApi.runStateOf("CI workflow run cancelled for main branch"))
        assertEquals(RunState.CANCELLED, NotificationsApi.runStateOf("CI workflow run canceled for main branch"))
        assertNull(NotificationsApi.runStateOf("Some check suite"))
        assertEquals(io.github.natank25.api.model.NotificationSubject.SECURITY_ALERT, NotificationsApi.subjectOf("RepositoryVulnerabilityAlert"))
        assertEquals(io.github.natank25.api.model.NotificationSubject.SECURITY_ALERT, NotificationsApi.subjectOf("RepositoryDependabotAlertsThread"))
    }
}
