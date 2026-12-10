package io.github.natank25.api

import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.PullRequestState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProjectsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `repository and owner projects, open ones once`() = runBlocking {
        val api = ProjectsApi(testClient(FakeHttpExecutor { ok(fixture("repositoryProjects.json")) }))
        assertEquals(listOf("PVT_1", "PVT_3"), api.projects(repo).map { it.id })
    }

    @Test
    fun `only single-select fields, unknown colors are gray`() = runBlocking {
        val api = ProjectsApi(testClient(FakeHttpExecutor { ok(fixture("projectFields.json")) }))
        val fields = api.singleSelectFields("PVT_1")
        assertEquals(listOf("Status", "Priority"), fields.map { it.name })
        assertEquals(listOf("Todo", "In Progress", "Done"), fields[0].options.map { it.name })
        assertEquals(OptionColor.YELLOW, fields[0].options[1].color)
        assertNull(fields[0].options[0].description)
        assertEquals(OptionColor.GRAY, fields[1].options[0].color)
    }

    @Test
    fun `items of every kind, without archived and hidden ones`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("projectItems.json")) }
        val items = ProjectsApi(testClient(http)).items("PVT_1", "Status")
        assertEquals(listOf("PVTI_issue", "PVTI_pr", "PVTI_draft"), items.map { it.id })
        assertEquals(listOf("o_doing", "o_done", null), items.map { it.optionId })
        val issue = items[0].content as ItemContent.IssueItem
        assertEquals(17, issue.issue.number)
        assertEquals("octo/hello", issue.repository)
        assertEquals(listOf("bug"), issue.issue.labels.map { it.name })
        val pr = items[1].content as ItemContent.PullRequestItem
        assertEquals(PullRequestState.MERGED, pr.state)
        assertEquals("octo/other", pr.repository)
        assertEquals("Write docs", items[2].content.title)
        assertEquals("Status", (http.requests[0].variables["fieldName"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun `setting and clearing an option`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            when {
                request.query.startsWith("mutation SetItemOption") ->
                    ok("""{"data":{"updateProjectV2ItemFieldValue":{"projectV2Item":{"id":"PVTI_1"}}}}""")
                request.query.startsWith("mutation ClearItemField") ->
                    ok("""{"data":{"clearProjectV2ItemFieldValue":{"projectV2Item":{"id":"PVTI_1"}}}}""")
                else -> error("unexpected")
            }
        }
        val api = ProjectsApi(testClient(http))
        api.setOption("PVT_1", "PVTI_1", "F_1", "o_done")
        api.setOption("PVT_1", "PVTI_1", "F_1", null)
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_1","fieldId":"F_1","optionId":"o_done"}"""), http.requests[0].variables)
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_1","fieldId":"F_1"}"""), http.requests[1].variables)
        assertTrue(http.requests[1].query.startsWith("mutation ClearItemField"))
    }

    @Test
    fun `missing scope is reported with the scope needed`() = runBlocking {
        val api = ProjectsApi(testClient(FakeHttpExecutor { ok(fixture("insufficientScopes.json")) }))
        try {
            api.projects(repo)
            fail("expected an error")
        } catch (e: GitHubApiException) {
            assertEquals(GitHubApiError.MissingScopes(listOf("read:project")), e.error)
        }
    }
}
