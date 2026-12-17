package io.github.natank25.api

import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectIteration
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.ViewSort
import kotlinx.serialization.json.jsonPrimitive
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.PullRequestState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

class ProjectsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `repository and owner projects, open ones once`() = runBlocking {
        val api = ProjectsApi(testClient(FakeHttpExecutor { ok(fixture("repositoryProjects.json")) }))
        assertEquals(listOf("PVT_1", "PVT_3"), api.projects(repo).map { it.id })
    }

    @Test
    fun `every field in order, by kind, unknown kinds skipped`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("projectFields.json")) }
        val fields = ProjectsApi(testClient(http)).fields("PVT_1")
        assertEquals(listOf("Title", "Status", "Notes", "Estimate", "Due", "Sprint", "Areas", "Assignees", "Priority"), fields.map { it.name })
        assertEquals(ProjectField.BuiltIn("PVTF_title", "Title", "TITLE"), fields[0])
        val status = fields[1] as ProjectField.SingleSelect
        assertEquals(listOf("Todo", "In Progress", "Done"), status.options.map { it.name })
        assertEquals(OptionColor.YELLOW, status.options[1].color)
        assertNull(status.options[0].description)
        assertEquals(ProjectField.Text("PVTF_notes", "Notes"), fields[2])
        assertEquals(ProjectField.Number("PVTF_estimate", "Estimate"), fields[3])
        assertEquals(ProjectField.Date("PVTF_due", "Due"), fields[4])
        val sprint = fields[5] as ProjectField.Iteration
        assertEquals(listOf(ProjectIteration("it_2", "Sprint 2", LocalDate.of(2026, 12, 14), 14)), sprint.iterations)
        assertEquals(LocalDate.of(2026, 11, 30), sprint.completed.single().startDate)
        assertEquals(LocalDate.of(2026, 12, 28), sprint.iterations.single().endDate)
        assertEquals(listOf("UI"), (fields[6] as ProjectField.MultiSelect).options.map { it.name })
        assertEquals("ASSIGNEES", (fields[7] as ProjectField.BuiltIn).type)
        assertEquals(OptionColor.GRAY, (fields[8] as ProjectField.SingleSelect).options[0].color)
    }

    @Test
    fun `views in GitHub's order with their columns`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("projectViews.json")) }
        val views = ProjectsApi(testClient(http)).views("PVT_1")
        assertEquals(listOf(ViewLayout.BOARD, ViewLayout.TABLE, ViewLayout.ROADMAP, ViewLayout.UNKNOWN), views.map { it.layout })
        assertEquals(ProjectView("PVTV_table", 2, "Backlog", ViewLayout.TABLE, listOf("PVTF_title", "PVTF_due", "PVTSSF_status"),
            "assignee:@me -status:Done", listOf("PVTSSF_status"), emptyList(), listOf(ViewSort("PVTF_due", descending = true))), views[1])
        assertEquals(listOf("PVTSSF_status"), views[0].columnFieldIds)
        assertEquals("", views[2].filter)
        assertEquals(emptyList<String>(), views[2].visibleFieldIds)
        assertTrue(http.requests[0].query.contains("views(first: 50, orderBy: { field: POSITION"))
    }

    @Test
    fun `items of every kind in order, with their values, without archived and hidden ones`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("projectItems.json")) }
        val items = ProjectsApi(testClient(http)).items("PVT_1")
        assertEquals(listOf("PVTI_issue", "PVTI_pr", "PVTI_draft"), items.map { it.id })
        assertEquals(listOf("o_doing", "o_done", null), items.map { it.optionId("PVTSSF_status") })
        val values = items[0].values
        assertEquals(FieldValue.Text("Seen on Linux"), values["PVTF_notes"])
        assertEquals(FieldValue.Number(2.5), values["PVTF_estimate"])
        assertEquals(FieldValue.Date(LocalDate.of(2026, 12, 24)), values["PVTF_due"])
        assertEquals(FieldValue.Iteration("it_2", "Sprint 2", LocalDate.of(2026, 12, 14), 14), values["PVTIF_sprint"])
        assertEquals(FieldValue.MultiSelect(listOf("m_ui")), values["PVTMSF_areas"])
        assertNull("a value that isn't a date is dropped", values["PVTF_other"])
        assertEquals(emptyMap<String, FieldValue>(), items[2].values)
        val issue = items[0].content as ItemContent.IssueItem
        assertEquals(17, issue.issue.number)
        assertEquals("octo/hello", issue.repository)
        assertEquals(listOf("bug"), issue.issue.labels.map { it.name })
        val pr = items[1].content as ItemContent.PullRequestItem
        assertEquals(PullRequestState.MERGED, pr.state)
        assertEquals("octo/other", pr.repository)
        assertEquals("Write docs", items[2].content.title)
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","after":null}"""), http.requests[0].variables)
        assertTrue(http.requests[0].query.contains("orderBy: { field: POSITION"))
    }

    @Test
    fun `items filtered by a view's filter`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("projectItems.json")) }
        val api = ProjectsApi(testClient(http))
        api.items("PVT_1", " assignee:@me ")
        api.items("PVT_1", " ")
        assertEquals("assignee:@me", http.requests[0].variables["query"]!!.jsonPrimitive.content)
        assertNull("a blank filter isn't sent", http.requests[1].variables["query"])
    }

    @Test
    fun `saving a view sends its filter and columns, and its layout when given`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"updateProjectV2View":{"projectV2View":{"id":"PVTV_1"}}}}""") }
        val api = ProjectsApi(testClient(http))
        api.updateView("PVTV_1", ViewLayout.BOARD, "label:bug", listOf("F_title", "F_due"))
        api.updateView("PVTV_1", null, "", emptyList())
        assertEquals(Json.parseToJsonElement("""{"viewId":"PVTV_1","layout":"BOARD_LAYOUT","filter":"label:bug","visibleFieldIds":["F_title","F_due"]}"""),
            http.requests[0].variables)
        assertEquals(Json.parseToJsonElement("""{"viewId":"PVTV_1","filter":"","visibleFieldIds":[]}"""), http.requests[1].variables)
        assertTrue(http.requests[0].query.startsWith("mutation UpdateProjectView"))
    }

    @Test
    fun `setting each kind of value, and clearing one`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            when {
                request.query.startsWith("mutation SetItemValue") ->
                    ok("""{"data":{"updateProjectV2ItemFieldValue":{"projectV2Item":{"id":"PVTI_1"}}}}""")
                request.query.startsWith("mutation ClearItemField") ->
                    ok("""{"data":{"clearProjectV2ItemFieldValue":{"projectV2Item":{"id":"PVTI_1"}}}}""")
                else -> error("unexpected")
            }
        }
        val api = ProjectsApi(testClient(http))
        val values = listOf(
            FieldValue.Text("hi") to """{"text":"hi"}""",
            FieldValue.Number(3.0) to """{"number":3.0}""",
            FieldValue.Date(LocalDate.of(2026, 1, 5)) to """{"date":"2026-01-05"}""",
            FieldValue.SingleSelect("o_done") to """{"singleSelectOptionId":"o_done"}""",
            FieldValue.MultiSelect(listOf("a", "b")) to """{"multiSelectOptionIds":["a","b"]}""",
            FieldValue.Iteration("it_2", "Sprint 2", LocalDate.of(2026, 12, 14), 14) to """{"iterationId":"it_2"}""",
        )
        values.forEach { (value, _) -> api.setValue("PVT_1", "PVTI_1", "F_1", value) }
        api.setValue("PVT_1", "PVTI_1", "F_1", null)
        values.forEachIndexed { i, (_, json) ->
            assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_1","fieldId":"F_1","value":$json}"""), http.requests[i].variables)
        }
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_1","fieldId":"F_1"}"""), http.requests.last().variables)
        assertTrue(http.requests.last().query.startsWith("mutation ClearItemField"))
    }

    @Test
    fun `adding, archiving, removing and converting items send the ids and read the item back`() = runBlocking {
        val draft = """{"id":"PVTI_9","isArchived":false,"fieldValues":{"nodes":[]},"content":{"__typename":"DraftIssue","id":"DI_1","title":"Plan"}}"""
        val http = FakeHttpExecutor { request ->
            when {
                request.query.startsWith("mutation AddProjectItem") -> ok("""{"data":{"addProjectV2ItemById":{"item":$draft}}}""")
                request.query.startsWith("mutation AddProjectDraft") -> ok("""{"data":{"addProjectV2DraftIssue":{"projectItem":$draft}}}""")
                request.query.startsWith("mutation ArchiveProjectItem") -> ok("""{"data":{"archiveProjectV2Item":{"item":{"id":"PVTI_9"}}}}""")
                request.query.startsWith("mutation DeleteProjectItem") -> ok("""{"data":{"deleteProjectV2Item":{"deletedItemId":"PVTI_9"}}}""")
                request.query.startsWith("mutation ConvertProjectDraft") -> ok("""{"data":{"convertProjectV2DraftIssueItemToIssue":{"item":$draft}}}""")
                else -> error("unexpected")
            }
        }
        val api = ProjectsApi(testClient(http))
        assertEquals("PVTI_9", api.addItem("PVT_1", "I_1").id)
        assertEquals(ItemContent.DraftItem("Plan"), api.addDraft("PVT_1", "Plan", "Some **text**").content)
        api.addDraft("PVT_1", "Plan", " ")
        api.archiveItem("PVT_1", "PVTI_9")
        api.deleteItem("PVT_1", "PVTI_9")
        api.convertDraft("PVTI_9", "R_1")
        val expected = listOf(
            """{"projectId":"PVT_1","contentId":"I_1"}""",
            """{"projectId":"PVT_1","title":"Plan","body":"Some **text**"}""",
            """{"projectId":"PVT_1","title":"Plan"}""",
            """{"projectId":"PVT_1","itemId":"PVTI_9"}""",
            """{"projectId":"PVT_1","itemId":"PVTI_9"}""",
            """{"itemId":"PVTI_9","repositoryId":"R_1"}""",
        )
        expected.forEachIndexed { i, json -> assertEquals(Json.parseToJsonElement(json), http.requests[i].variables) }
    }

    @Test
    fun `moving an item sends the item above it, or none for the top`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"updateProjectV2ItemPosition":{"clientMutationId":null}}}""") }
        val api = ProjectsApi(testClient(http))
        api.setPosition("PVT_1", "PVTI_2", "PVTI_1")
        api.setPosition("PVT_1", "PVTI_2", null)
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_2","afterId":"PVTI_1"}"""), http.requests[0].variables)
        assertEquals(Json.parseToJsonElement("""{"projectId":"PVT_1","itemId":"PVTI_2"}"""), http.requests[1].variables)
        assertTrue(http.requests[0].query.startsWith("mutation SetItemPosition"))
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
