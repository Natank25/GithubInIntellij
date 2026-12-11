package io.github.natank25.api

import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.IssueDraft
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueTemplate
import io.github.natank25.api.model.MilestoneChange
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class IssueEditApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private val issueJson = """{"id":"I_1","number":42,"title":"New","state":"OPEN","url":"https://github.com/octo/hello/issues/42",
        |"createdAt":"2026-12-10T10:00:00Z","updatedAt":"2026-12-10T10:00:00Z","comments":{"totalCount":0}}""".trimMargin()

    private fun api(vararg responses: Pair<String, String>): Pair<IssuesApi, FakeHttpExecutor> {
        val http = FakeHttpExecutor { request ->
            val body = responses.firstOrNull { request.query.contains(it.first) }?.second ?: error("unexpected ${request.query.take(60)}")
            ok(body)
        }
        return IssuesApi(testClient(http)) to http
    }

    @Test
    fun `create sends only the fields that are set`() = runBlocking {
        val (api, http) = api("createIssue" to """{"data":{"createIssue":{"issue":$issueJson}}}""")
        val issue = api.createIssue("R_1", IssueDraft("New", "Body", labelIds = listOf("L_1")))
        assertEquals(42, issue.number)
        assertEquals(
            Json.parseToJsonElement("""{"repositoryId":"R_1","title":"New","body":"Body","labelIds":["L_1"]}"""),
            http.requests.single().variables["input"],
        )
    }

    @Test
    fun `update input sends changed fields and an explicit null to clear the milestone`() {
        assertEquals(
            Json.parseToJsonElement("""{"id":"I_1","title":"T","assigneeIds":[],"milestoneId":null}"""),
            IssuesApi.updateInput("I_1", IssueChanges(title = "T", assigneeIds = emptyList(), milestone = MilestoneChange.Clear)),
        )
        assertEquals(
            Json.parseToJsonElement("""{"id":"I_1","body":"B","labelIds":["L_1","L_2"],"milestoneId":"M_1"}"""),
            IssuesApi.updateInput("I_1", IssueChanges(body = "B", labelIds = listOf("L_1", "L_2"), milestone = MilestoneChange.Set("M_1"))),
        )
        assertEquals(Json.parseToJsonElement("""{"id":"I_1"}"""), IssuesApi.updateInput("I_1", IssueChanges()))
    }

    @Test
    fun `close sends the reason and reopen the id`() = runBlocking {
        val closed = issueJson.replace("\"OPEN\"", "\"CLOSED\"")
        val (api, http) = api(
            "closeIssue" to """{"data":{"closeIssue":{"issue":$closed}}}""",
            "reopenIssue" to """{"data":{"reopenIssue":{"issue":$issueJson}}}""",
        )
        assertEquals(IssueState.CLOSED, api.closeIssue("I_1", CloseReason.NOT_PLANNED).state)
        assertEquals(JsonPrimitive("NOT_PLANNED"), http.requests[0].variables["stateReason"])
        assertEquals(JsonPrimitive("I_1"), http.requests[0].variables["issueId"])
        assertEquals(IssueState.OPEN, api.reopenIssue("I_1").state)
        assertEquals(JsonObject(mapOf("issueId" to JsonPrimitive("I_1"))), http.requests[1].variables)
    }

    @Test
    fun `repository id and templates`() = runBlocking {
        val (api, _) = api(
            "RepositoryId" to """{"data":{"repository":{"id":"R_1"}}}""",
            "issueTemplates" to """{"data":{"repository":{"issueTemplates":[
                {"name":"Bug","about":"Report","title":"[Bug]: ","body":"## Steps","labels":{"nodes":[{"name":"bug"}]},"assignees":{"nodes":[{"login":"octocat"}]}},
                {"name":"Form","about":null,"title":null,"body":null}
            ]}}}""",
        )
        assertEquals("R_1", api.repositoryId(repo))
        assertEquals(
            listOf(
                IssueTemplate("Bug", "Report", "[Bug]: ", "## Steps", listOf("bug"), listOf("octocat")),
                IssueTemplate("Form", null, null, null, emptyList(), emptyList()),
            ),
            api.issueTemplates(repo),
        )
    }

    @Test
    fun `issue type`() = runBlocking {
        val (api, http) = api("IssueType" to """{"data":{"repository":{"issue":{"issueType":{"name":"Bug"}}}}}""")
        assertEquals("Bug", api.issueType(repo, 42))
        assertEquals(JsonPrimitive(42), http.requests[0].variables["number"])
        val (untyped, _) = api("IssueType" to """{"data":{"repository":{"issue":{"issueType":null}}}}""")
        assertEquals(null, untyped.issueType(repo, 42))
    }
}
