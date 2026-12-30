package io.github.natank25.api

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.SubjectState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubjectStatesApiTest {
    @Test
    fun `states of a batch of issues and pull requests in one repository`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("subjectStates.json")) }
        val states = SubjectStatesApi(testClient(http)).states("octo/hello", listOf(3, 7, 8, 12, 40, 41, 99))
        val request = http.requests.single()
        assertTrue(request.query.contains("s24: issueOrPullRequest(number: \$n24)"))
        assertEquals("octo", request.variables["owner"]!!.jsonPrimitive.content)
        assertEquals("hello", request.variables["name"]!!.jsonPrimitive.content)
        assertEquals("unused numbers repeat the first", "3", request.variables["n24"]!!.jsonPrimitive.content)
        assertEquals(
            mapOf(3 to SubjectState.OPEN, 7 to SubjectState.NOT_PLANNED, 8 to SubjectState.CLOSED, 12 to SubjectState.MERGED,
                40 to SubjectState.DRAFT, 41 to SubjectState.CLOSED),
            states,
        )
    }

    @Test
    fun `a duplicate is shown as not planned`() {
        assertEquals(SubjectState.NOT_PLANNED, SubjectStatesApi.stateOf(SubjectStateDto("Issue", 1, "CLOSED", "DUPLICATE")))
        assertNull(SubjectStatesApi.stateOf(SubjectStateDto("Discussion", 1, "OPEN")))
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
