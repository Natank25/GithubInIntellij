package io.github.natank25.projects.board

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.SingleSelectField
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class ProjectBoardViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private val roadmap = ProjectSummary("P1", 1, "Roadmap", "https://github.com/users/octo/projects/1")
    private val personal = ProjectSummary("P2", 2, "Personal", "https://github.com/users/octo/projects/2")
    private fun option(id: String, name: String) = ProjectOption(id, name, OptionColor.GRAY, null)
    private val status = SingleSelectField("F_status", "Status", listOf(option("todo", "Todo"), option("doing", "In Progress"), option("done", "Done")))
    private val priority = SingleSelectField("F_prio", "Priority", listOf(option("p1", "P1")))

    private fun issue(number: Int, title: String, repository: String = "octo/hello", label: String? = null, assignee: String? = null) =
        ItemContent.IssueItem(
            Issue(
                id = "I_$number", number = number, title = title, state = IssueState.OPEN, stateReason = null,
                url = "https://github.com/$repository/issues/$number", author = null,
                createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, closedAt = null,
                labels = listOfNotNull(label?.let { Label("L_$it", it, "ffffff", null) }),
                assignees = listOfNotNull(assignee?.let { Actor(it, "", "") }),
                milestone = null, commentCount = 0,
            ),
            repository,
        )

    private val notes = ProjectField.Text("F_notes", "Notes")

    private fun item(id: String, status: String?, content: ItemContent, priority: String? = null) = ProjectItem(id, content,
        listOfNotNull(status?.let { "F_status" to FieldValue.SingleSelect(it) }, priority?.let { "F_prio" to FieldValue.SingleSelect(it) }).toMap())

    private val items = listOf(
        item("A", "todo", issue(1, "Crash on start", label = "bug"), priority = "p1"),
        item("B", "doing", issue(2, "Add dark theme", assignee = "mona")),
        item("C", null, ItemContent.DraftItem("Write docs")),
        item("D", "done", issue(3, "Other repository task", repository = "octo/other")),
        item("E", "deleted-option", issue(4, "Option was removed")),
    )

    private inner class FakeSource : BoardSource {
        var remembered: String? = null
        val rememberedFields = mutableMapOf<String, String>()
        val moves = mutableListOf<Triple<String, String, FieldValue?>>()
        var failMoves: GitHubApiError? = null
        var moveGate: CompletableDeferred<Unit>? = null
        var itemsRequests = mutableListOf<String>()

        override suspend fun projects(refresh: Boolean) = listOf(roadmap, personal)
        override suspend fun fields(projectId: String, refresh: Boolean): List<ProjectField> =
            if (projectId == "P1") listOf(notes, priority, status) else emptyList()
        override suspend fun items(projectId: String): List<ProjectItem> {
            itemsRequests += projectId
            return if (projectId == "P1") items else emptyList()
        }
        override suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?) {
            moveGate?.await()
            moves += Triple(itemId, fieldId, value)
            failMoves?.let { throw GitHubApiException(it) }
        }
        override fun rememberedProject() = remembered
        override fun rememberProject(projectId: String) { remembered = projectId }
        override fun rememberedField(projectId: String) = rememberedFields[projectId]
        override fun rememberField(projectId: String, fieldId: String) { rememberedFields[projectId] = fieldId }
        val layouts = mutableMapOf<String, ProjectLayout>()
        val columns = mutableMapOf<String, List<String>?>()
        var views = listOf(ProjectView("V1", 1, "Table", ViewLayout.TABLE, listOf("F_title", "F_notes")))
        override suspend fun views(projectId: String, refresh: Boolean) = if (projectId == "P1") views else emptyList()
        override fun rememberedLayout(projectId: String) = layouts[projectId]
        override fun rememberLayout(projectId: String, layout: ProjectLayout) { layouts[projectId] = layout }
        override fun rememberedColumns(projectId: String) = columns[projectId]
        override fun rememberColumns(projectId: String, fieldIds: List<String>?) { columns[projectId] = fieldIds }
    }

    private fun loaded(source: FakeSource = FakeSource()): Pair<ProjectBoardViewModel, FakeSource> = runBlocking {
        val model = ProjectBoardViewModel(scope, source)
        model.load()
        withTimeout(5_000) { model.state.first { !it.loading && it.items.isNotEmpty() } }
        model to source
    }

    private fun BoardState.columnIds() = columns.map { column -> (column.option?.name ?: "none") to column.items.map { it.id } }

    @Test
    fun `first project and its Status field, items without a known option first`() {
        val (model, source) = loaded()
        val state = model.state.value
        assertEquals(roadmap, state.project)
        assertEquals(status, state.field)
        assertEquals(listOf(priority, status), state.columnFields)
        assertEquals(listOf("P1"), source.itemsRequests)
        assertEquals(
            listOf("none" to listOf("C", "E"), "Todo" to listOf("A"), "In Progress" to listOf("B"), "Done" to listOf("D")),
            state.columnIds(),
        )
    }

    @Test
    fun `remembered project and field are used`(): Unit = runBlocking {
        val source = FakeSource().apply { remembered = "P1"; rememberedFields["P1"] = "F_prio" }
        val model = ProjectBoardViewModel(scope, source)
        model.load()
        val state = withTimeout(5_000) { model.state.first { !it.loading && it.field != null } }
        assertEquals(priority, state.field)
        assertEquals(listOf("P1"), source.itemsRequests)
    }

    @Test
    fun `table layout and columns, remembered per project`() {
        val (model, source) = loaded()
        assertEquals(ProjectLayout.BOARD, model.state.value.layout)
        assertEquals("GitHub's table view", listOf("Title", "Notes"), model.state.value.tableColumns.map { it.name })
        model.setLayout(ProjectLayout.TABLE)
        model.setTableColumns(listOf("F_prio", "F_notes"))
        assertEquals(ProjectLayout.TABLE, source.layouts["P1"])
        assertEquals(listOf("Title", "Priority", "Notes"), model.state.value.tableColumns.map { it.name })
        model.setQuery("dark")
        assertEquals("the filter applies to the table", listOf("B"), model.state.value.visibleItems.map { it.id })
        model.setTableColumns(null)
        assertEquals(listOf("Title", "Notes"), model.state.value.tableColumns.map { it.name })
        val (again, _) = loaded(source)
        assertEquals(ProjectLayout.TABLE, again.state.value.layout)
    }

    @Test
    fun `switching the field regroups without reloading`() {
        val (model, source) = loaded()
        model.selectField(priority)
        val state = model.state.value
        assertEquals(listOf("none" to listOf("B", "C", "D", "E"), "P1" to listOf("A")), state.columnIds())
        assertEquals(listOf("P1"), source.itemsRequests)
        assertEquals("F_prio", source.rememberedFields["P1"])
    }

    @Test
    fun `any field's value is set at once and sent, and put back when refused`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.setValue("A", "F_notes", FieldValue.Text("on Linux"))
        assertEquals(FieldValue.Text("on Linux"), model.state.value.items.first { it.id == "A" }.values["F_notes"])
        withTimeout(5_000) { while (source.moves.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(Triple("A", "F_notes", FieldValue.Text("on Linux")), source.moves.single())
        source.failMoves = GitHubApiError.MissingScopes(listOf("project"))
        model.setValue("A", "F_notes", null)
        withTimeout(5_000) { model.state.first { s -> s.items.first { it.id == "A" }.values["F_notes"] == FieldValue.Text("on Linux") } }
        assertEquals("the other fields are untouched", "p1", model.state.value.items.first { it.id == "A" }.optionId("F_prio"))
    }

    @Test
    fun `filtering by text, label, user and repository`() {
        val (model, _) = loaded()
        model.setQuery("crash")
        assertEquals(listOf("A"), model.state.value.columns.flatMap { c -> c.items.map { it.id } })
        model.setQuery("#2")
        assertEquals(listOf("B"), model.state.value.columns.flatMap { c -> c.items.map { it.id } })
        model.setQuery("bug")
        assertEquals(listOf("A"), model.state.value.columns.flatMap { c -> c.items.map { it.id } })
        model.setQuery("@mona")
        assertEquals(listOf("B"), model.state.value.columns.flatMap { c -> c.items.map { it.id } })
        model.setQuery("")
        model.setOnlyRepository("octo/hello")
        // Drafts have no repository and stay; the other repository's item goes.
        assertEquals(listOf("C", "E", "A", "B"), model.state.value.columns.flatMap { c -> c.items.map { it.id } })
    }

    @Test
    fun `no-option column is hidden when empty`() {
        val (model, _) = loaded()
        model.setQuery("dark")
        assertEquals(listOf("Todo", "In Progress", "Done"), model.state.value.columns.map { it.option?.name })
    }

    @Test
    fun `move is shown at once and sent`(): Unit = runBlocking {
        val (model, source) = loaded()
        val gate = CompletableDeferred<Unit>()
        source.moveGate = gate
        model.move("A", "done")
        assertEquals("done", model.state.value.items.first { it.id == "A" }.optionId("F_status"))
        gate.complete(Unit)
        withTimeout(5_000) { while (source.moves.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(Triple("A", "F_status", FieldValue.SingleSelect("done"))), source.moves)
        model.move("A", null)
        withTimeout(5_000) { while (source.moves.size < 2) kotlinx.coroutines.delay(10) }
        assertNull(model.state.value.items.first { it.id == "A" }.optionId("F_status"))
    }

    @Test
    fun `refused move goes back and is reported`(): Unit = runBlocking {
        val (model, source) = loaded()
        source.failMoves = GitHubApiError.MissingScopes(listOf("project"))
        // Undispatched: subscribed before the move, since moveFailures doesn't replay.
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.moveFailures.first() } }
        model.move("B", "done")
        assertEquals(GitHubApiError.MissingScopes(listOf("project")), failure.await())
        withTimeout(5_000) { model.state.first { s -> s.items.first { it.id == "B" }.optionId("F_status") == "doing" } }
    }

    @Test
    fun `moving to the same column does nothing`() {
        val (model, source) = loaded()
        model.move("A", "todo")
        model.move("unknown", "todo")
        Thread.sleep(100)
        assertEquals(emptyList<Any>(), source.moves)
    }

    @Test
    fun `choosing a project remembers it and loads its fields`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.selectProject(personal)
        val state = withTimeout(5_000) { model.state.first { !it.loading && it.project == personal } }
        assertEquals("P2", source.remembered)
        assertNull(state.field)
        assertEquals(emptyList<BoardColumn>(), state.columns)
    }

    @Test
    fun `load errors are shown`(): Unit = runBlocking {
        val source = object : BoardSource by FakeSource() {
            override suspend fun projects(refresh: Boolean): List<ProjectSummary> =
                throw GitHubApiException(GitHubApiError.MissingScopes(listOf("read:project")))
        }
        val model = ProjectBoardViewModel(scope, source)
        model.load()
        val state = withTimeout(5_000) { model.state.first { it.error != null } }
        assertEquals(GitHubApiError.MissingScopes(listOf("read:project")), state.error)
    }
}
