package io.github.natank25.projects.board

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.SingleSelectField
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.ViewSort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.time.Duration

class ProjectBoardViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private val roadmap = ProjectSummary("P1", 1, "Roadmap", "https://github.com/users/octo/projects/1")
    private val personal = ProjectSummary("P2", 2, "Personal", "https://github.com/users/octo/projects/2")
    private fun option(id: String, name: String) = ProjectOption(id, name, OptionColor.GRAY, null)
    private val title = ProjectField.BuiltIn("F_title", "Title", "TITLE")
    private val status = SingleSelectField("F_status", "Status", listOf(option("todo", "Todo"), option("doing", "In Progress"), option("done", "Done")))
    private val priority = SingleSelectField("F_prio", "Priority", listOf(option("p1", "P1")))
    private val notes = ProjectField.Text("F_notes", "Notes")

    private val boardView = ProjectView("V_board", 1, "Board", ViewLayout.BOARD, listOf("F_title", "F_status"))
    private val tableView = ProjectView("V_table", 2, "Mine", ViewLayout.TABLE, listOf("F_title", "F_notes"), filter = "assignee:@me",
        groupByFieldIds = listOf("F_status"), sortBy = listOf(ViewSort("F_notes", descending = true)))
    private val priorityBoard = ProjectView("V_prio", 3, "By priority", ViewLayout.BOARD, emptyList(), columnFieldIds = listOf("F_prio"))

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

    private fun item(id: String, status: String?, content: ItemContent, priority: String? = null, notes: String? = null) = ProjectItem(id, content,
        listOfNotNull(
            status?.let { "F_status" to FieldValue.SingleSelect(it) },
            priority?.let { "F_prio" to FieldValue.SingleSelect(it) },
            notes?.let { "F_notes" to FieldValue.Text(it) },
        ).toMap())

    private val items = listOf(
        item("A", "todo", issue(1, "Crash on start", label = "bug"), priority = "p1", notes = "a"),
        item("B", "doing", issue(2, "Add dark theme", assignee = "mona"), notes = "b"),
        item("C", null, ItemContent.DraftItem("Write docs")),
        item("D", "done", issue(3, "Other repository task", repository = "octo/other")),
        item("E", "deleted-option", issue(4, "Option was removed")),
    )
    /** What GitHub returns for "assignee:@me": a subset, in the project's order. */
    private val mine = listOf(items[0], items[1])

    private inner class FakeSource : BoardSource {
        var remembered: String? = null
        val rememberedViews = mutableMapOf<String, String>()
        val local = mutableMapOf<String, LocalViewSettings>()
        val moves = mutableListOf<Triple<String, String, FieldValue?>>()
        var failMoves: GitHubApiError? = null
        var moveGate: CompletableDeferred<Unit>? = null
        val itemsRequests = mutableListOf<Pair<String, String?>>()
        var views = listOf(boardView, tableView, priorityBoard)
        val updates = mutableListOf<Pair<String, ViewUpdate>>()
        var failUpdate: GitHubApiError? = null
        var badFilter: String? = null
        val added = mutableListOf<String>()
        val takenOut = mutableListOf<Pair<String, String>>()
        var failItems: GitHubApiError? = null
        var itemGate: CompletableDeferred<Unit>? = null
        /** What GitHub has now, when changed since the first read (unfiltered). */
        var changedItems: List<ProjectItem>? = null

        val positions = mutableListOf<Pair<String, String?>>()
        override suspend fun setPosition(projectId: String, itemId: String, afterId: String?) {
            moveGate?.await()
            failMoves?.let { throw GitHubApiException(it) }
            positions += itemId to afterId
        }

        override suspend fun addItem(projectId: String, contentId: String): ProjectItem {
            failItems?.let { throw GitHubApiException(it) }
            added += contentId
            return ProjectItem("N", issue(9, "Found"))
        }
        override suspend fun addDraft(projectId: String, title: String, body: String?): ProjectItem {
            added += "draft:$title:$body"
            return ProjectItem("DR", ItemContent.DraftItem(title))
        }
        override suspend fun archiveItem(projectId: String, itemId: String) = takeOut("archive", itemId)
        override suspend fun deleteItem(projectId: String, itemId: String) = takeOut("delete", itemId)
        private suspend fun takeOut(what: String, itemId: String) {
            itemGate?.await()
            failItems?.let { throw GitHubApiException(it) }
            takenOut += what to itemId
        }
        override suspend fun convertDraft(itemId: String) = ProjectItem(itemId, issue(10, "Write docs"))

        override suspend fun projects(refresh: Boolean) = listOf(roadmap, personal)
        override suspend fun fields(projectId: String, refresh: Boolean): List<ProjectField> =
            if (projectId == "P1") listOf(title, notes, priority, status) else emptyList()
        override suspend fun views(projectId: String, refresh: Boolean) = if (projectId == "P1") views else emptyList()
        /** When set, item reads for a filter wait for it (the first read, with no filter, never does). */
        var filterGate: CompletableDeferred<Unit>? = null
        override suspend fun items(projectId: String, query: String?): List<ProjectItem> {
            itemsRequests += projectId to query
            if (query != null) filterGate?.await()
            if (query != null && query == badFilter) throw GitHubApiException(GitHubApiError.GraphQL(listOf("bad filter")))
            if (projectId != "P1") return emptyList()
            return if (query == "assignee:@me") mine else changedItems ?: items
        }
        override suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?) {
            moveGate?.await()
            moves += Triple(itemId, fieldId, value)
            failMoves?.let { throw GitHubApiException(it) }
        }
        override suspend fun updateView(projectId: String, viewId: String, update: ViewUpdate) {
            failUpdate?.let { throw GitHubApiException(it) }
            updates += viewId to update
        }
        override fun rememberedProject() = remembered
        override fun rememberProject(projectId: String) { remembered = projectId }
        override fun rememberedView(projectId: String) = rememberedViews[projectId]
        override fun rememberView(projectId: String, viewId: String) { rememberedViews[projectId] = viewId }
        override fun localSettings(viewId: String) = local[viewId]
        override fun rememberLocalSettings(viewId: String, settings: LocalViewSettings) { local[viewId] = settings }
    }

    private fun loaded(source: FakeSource = FakeSource()): Pair<ProjectBoardViewModel, FakeSource> = runBlocking {
        val model = ProjectBoardViewModel(scope, source, filterDebounce = Duration.ZERO)
        model.load()
        withTimeout(5_000) { model.state.first { !it.loading && it.items.isNotEmpty() } }
        model to source
    }

    private fun ProjectBoardViewModel.waitFor(check: (BoardState) -> Boolean): BoardState =
        runBlocking { withTimeout(5_000) { state.first { !it.loading && check(it) } } }

    private fun BoardState.columnIds() = columns.map { column -> (column.option?.name ?: "none") to column.items.map { it.id } }

    @Test
    fun `first project and its first view, a board by Status`() {
        val (model, source) = loaded()
        val state = model.state.value
        assertEquals(roadmap, state.project)
        assertEquals(listOf("V_board", "V_table", "V_prio"), state.views.map { it.id })
        assertEquals(boardView, state.view)
        assertEquals(ProjectLayout.BOARD, state.layout)
        assertEquals(status, state.field)
        assertEquals(listOf("P1" to null), source.itemsRequests)
        assertEquals(
            listOf("none" to listOf("C", "E"), "Todo" to listOf("A"), "In Progress" to listOf("B"), "Done" to listOf("D")),
            state.columnIds(),
        )
        assertFalse(state.modified)
    }

    @Test
    fun `a table view loads its filter's items, with its columns, grouping and sort`() {
        val (model, source) = loaded()
        model.selectView("V_table")
        val state = model.waitFor { it.viewId == "V_table" && it.items == mine }
        assertEquals("P1" to "assignee:@me", source.itemsRequests.last())
        assertEquals("V_table", source.rememberedViews["P1"])
        assertEquals(ProjectLayout.TABLE, state.layout)
        assertEquals(listOf(title, notes), state.tableColumns)
        assertEquals(status, state.groupByField)
        assertEquals("sorted by notes, descending", listOf("B", "A"), state.visibleItems.map { it.id })
    }

    @Test
    fun `a board view uses its own columns field`() {
        val (model, _) = loaded()
        model.selectView("V_prio")
        val state = model.waitFor { it.viewId == "V_prio" }
        assertEquals(priority, state.field)
        assertEquals(listOf("none" to listOf("B", "C", "D", "E"), "P1" to listOf("A")), state.columnIds())
    }

    @Test
    fun `views with a loaded filter don't load again`() {
        val (model, source) = loaded()
        model.selectView("V_prio")
        model.waitFor { it.viewId == "V_prio" }
        assertEquals(listOf("P1" to null), source.itemsRequests)
    }

    @Test
    fun `remembered project and view are used`() {
        val source = FakeSource().apply { remembered = "P1"; rememberedViews["P1"] = "V_table" }
        val (model, _) = loaded(source)
        assertEquals("V_table", model.state.value.viewId)
        assertEquals(listOf("P1" to "assignee:@me"), source.itemsRequests)
    }

    @Test
    fun `changes mark the view as modified until they are undone or discarded`() {
        val (model, source) = loaded()
        model.setLayout(ProjectLayout.TABLE)
        model.selectField(priority)
        assertTrue(model.state.value.modified)
        assertTrue(model.state.value.canSave)
        model.setLayout(ProjectLayout.BOARD)
        model.selectField(status)
        assertFalse("back to the saved settings", model.state.value.modified)
        model.setFilter("label:bug")
        model.waitFor { it.items == items && source.itemsRequests.last() == ("P1" to "label:bug") }
        assertTrue(model.state.value.modified)
        model.selectView("V_table")
        model.waitFor { it.viewId == "V_table" }
        assertTrue("other views keep their changes", model.state.value.isModified("V_board"))
        model.selectView("V_board")
        model.waitFor { it.viewId == "V_board" }
        assertEquals("label:bug", model.state.value.settings?.filter)
        model.discard()
        val state = model.waitFor { !it.modified }
        assertEquals("", state.settings?.filter)
    }

    @Test
    fun `switching away from a filter while its items load doesn't leave the view loading`() {
        val (model, source) = loaded()
        source.filterGate = CompletableDeferred()
        model.setFilter("label:bug")
        model.state.let { state -> runBlocking { withTimeout(5_000) { state.first { it.loading } } } }
        model.setFilter("")
        val state = model.waitFor { it.settings?.filter == "" }
        assertEquals(items, state.items)
    }

    @Test
    fun `saving sends what GitHub stores and keeps the rest in the IDE`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.setFilter("label:bug")
        model.setTableColumns(listOf("F_notes", "F_status"))
        model.setLayout(ProjectLayout.TABLE)
        model.setGroupBy("F_prio")
        model.toggleSort("F_notes")
        model.save()
        val state = model.waitFor { !it.saving && !it.modified }
        assertEquals(listOf("V_board" to ViewUpdate(ViewLayout.TABLE, "label:bug", listOf("F_title", "F_notes", "F_status"))), source.updates)
        assertEquals(LocalViewSettings(null, "F_prio", ViewSort("F_notes", false)), source.local["V_board"])
        assertEquals(ViewLayout.TABLE, state.view?.layout)
        assertEquals("label:bug", state.view?.filter)
    }

    @Test
    fun `saving only what GitHub can't store doesn't call GitHub`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.selectField(priority)
        model.save()
        model.waitFor { !it.saving && !it.modified }
        assertEquals(emptyList<Any>(), source.updates)
        assertEquals("F_prio", source.local["V_board"]?.columnFieldId)
    }

    @Test
    fun `a failed save keeps the changes and is reported`(): Unit = runBlocking {
        val (model, source) = loaded()
        source.failUpdate = GitHubApiError.MissingScopes(listOf("project"))
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.saveFailures.first() } }
        model.setLayout(ProjectLayout.TABLE)
        model.save()
        assertEquals(GitHubApiError.MissingScopes(listOf("project")), failure.await())
        val state = model.waitFor { !it.saving }
        assertTrue(state.modified)
        assertNull(source.local["V_board"])
    }

    @Test
    fun `settings saved in the IDE replace GitHub's columns field, grouping and sort`() {
        val source = FakeSource().apply { local["V_table"] = LocalViewSettings(null, null, null); rememberedViews["P1"] = "V_table" }
        val (model, _) = loaded(source)
        val state = model.state.value
        assertNull(state.groupByField)
        assertEquals("the project's order", listOf("A", "B"), state.visibleItems.map { it.id })
    }

    @Test
    fun `a filter GitHub refuses is shown under the filter`() {
        val (model, source) = loaded()
        source.badFilter = "is:"
        model.setFilter("is:")
        val state = model.waitFor { it.filterError != null }
        assertEquals(GitHubApiError.GraphQL(listOf("bad filter")), state.filterError)
        assertEquals(emptyList<ProjectItem>(), state.items)
        assertNull("the tab still works", state.error)
        model.setFilter("")
        model.waitFor { it.filterError == null && it.items == items }
    }

    @Test
    fun `a project without views gets one local view, which can't be saved`() {
        val source = FakeSource().apply { views = emptyList() }
        val (model, _) = loaded(source)
        val state = model.state.value
        assertEquals(listOf(ProjectViews.LOCAL_VIEW_ID), state.views.map { it.id })
        assertEquals(ProjectLayout.TABLE, state.layout)
        model.setLayout(ProjectLayout.BOARD)
        assertTrue(model.state.value.modified)
        assertFalse(model.state.value.canSave)
    }

    @Test
    fun `the table columns go back to the view's with null`() {
        val (model, _) = loaded()
        model.setTableColumns(listOf("F_prio"))
        assertEquals(listOf(title, priority), model.state.value.tableColumns)
        model.setTableColumns(null)
        assertFalse(model.state.value.modified)
    }

    @Test
    fun `only this repository`() {
        val (model, _) = loaded()
        model.setOnlyRepository("octo/hello")
        // Drafts have no repository and stay; the other repository's item goes.
        assertEquals(listOf("A", "B", "C", "E"), model.state.value.visibleItems.map { it.id })
    }

    @Test
    fun `any field's value is set at once and sent, and put back when refused`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.setValue("A", "F_notes", FieldValue.Text("on Linux"))
        assertEquals(FieldValue.Text("on Linux"), model.state.value.items.first { it.id == "A" }.values["F_notes"])
        withTimeout(5_000) { while (source.moves.isEmpty()) delay(10) }
        assertEquals(Triple("A", "F_notes", FieldValue.Text("on Linux")), source.moves.single())
        source.failMoves = GitHubApiError.MissingScopes(listOf("project"))
        model.setValue("A", "F_notes", null)
        withTimeout(5_000) { model.state.first { s -> s.items.first { it.id == "A" }.values["F_notes"] == FieldValue.Text("on Linux") } }
        assertEquals("the other fields are untouched", "p1", model.state.value.items.first { it.id == "A" }.optionId("F_prio"))
    }

    @Test
    fun `move is shown at once and sent`(): Unit = runBlocking {
        val (model, source) = loaded()
        val gate = CompletableDeferred<Unit>()
        source.moveGate = gate
        model.move("A", "done")
        assertEquals("done", model.state.value.items.first { it.id == "A" }.optionId("F_status"))
        gate.complete(Unit)
        withTimeout(5_000) { while (source.moves.isEmpty()) delay(10) }
        assertEquals(listOf(Triple("A", "F_status", FieldValue.SingleSelect("done"))), source.moves)
        model.move("A", null)
        withTimeout(5_000) { while (source.moves.size < 2) delay(10) }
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
    fun `an added issue lands last, in the column it was added in`() {
        val (model, source) = loaded()
        model.addExisting("I_9", "doing")
        val state = model.waitFor { s -> s.items.any { it.id == "N" } }
        assertEquals("doing", state.items.last().optionId("F_status"))
        assertEquals(listOf("I_9"), source.added)
        assertEquals(listOf(Triple("N", "F_status", FieldValue.SingleSelect("doing"))), source.moves)
    }

    @Test
    fun `a draft added without a column gets no value`() {
        val (model, source) = loaded()
        model.addDraft("Plan", null)
        model.waitFor { s -> s.items.any { it.id == "DR" } }
        assertEquals(listOf("draft:Plan:null"), source.added)
        assertTrue(source.moves.isEmpty())
    }

    @Test
    fun `a refused add is reported and adds nothing`(): Unit = runBlocking {
        val (model, source) = loaded()
        source.failItems = GitHubApiError.MissingScopes(listOf("project"))
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.actionFailures.first() } }
        model.addExisting("I_9", "doing")
        assertEquals(ItemActionFailure(ItemAction.ADD, GitHubApiError.MissingScopes(listOf("project"))), failure.await())
        assertEquals(items.map { it.id }, model.state.value.items.map { it.id })
    }

    @Test
    fun `an archived item leaves at once and is sent`(): Unit = runBlocking {
        val (model, source) = loaded()
        val gate = CompletableDeferred<Unit>()
        source.itemGate = gate
        model.archive("B")
        assertEquals(listOf("A", "C", "D", "E"), model.state.value.items.map { it.id })
        gate.complete(Unit)
        withTimeout(5_000) { while (source.takenOut.isEmpty()) delay(10) }
        assertEquals(listOf("archive" to "B"), source.takenOut)
    }

    @Test
    fun `a refused remove puts the item back in its place and is reported`(): Unit = runBlocking {
        val (model, source) = loaded()
        source.failItems = GitHubApiError.MissingScopes(listOf("project"))
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.actionFailures.first() } }
        model.remove("B")
        assertEquals(ItemAction.REMOVE, failure.await().action)
        model.waitFor { s -> s.items.map { it.id } == listOf("A", "B", "C", "D", "E") }
    }

    @Test
    fun `a converted draft shows its issue`() {
        val (model, _) = loaded()
        model.convertDraft("C")
        model.waitFor { s -> s.items.first { it.id == "C" }.content is ItemContent.IssueItem }
        model.convertDraft("A")
        assertEquals("only drafts are converted", 1, model.state.value.items.count { (it.content as? ItemContent.IssueItem)?.issue?.number == 10 })
    }

    @Test
    fun `reordering is shown at once and sent with the item now above`(): Unit = runBlocking {
        val (model, source) = loaded()
        val gate = CompletableDeferred<Unit>()
        source.moveGate = gate
        model.reorder("D", "A")
        assertEquals(listOf("A", "D", "B", "C", "E"), model.state.value.items.map { it.id })
        gate.complete(Unit)
        withTimeout(5_000) { while (source.positions.isEmpty()) delay(10) }
        assertEquals(listOf("D" to "A"), source.positions)
        assertTrue("no value changes", source.moves.isEmpty())
    }

    @Test
    fun `a drop in another column sets the position and the value`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.moveTo("A", "done", null)
        assertEquals("A", model.state.value.items.first().id)
        assertEquals("done", model.state.value.items.first().optionId("F_status"))
        withTimeout(5_000) { while (source.moves.isEmpty()) delay(10) }
        assertEquals(emptyList<Pair<String, String?>>(), source.positions)
        assertEquals(listOf(Triple("A", "F_status", FieldValue.SingleSelect("done"))), source.moves)
    }

    @Test
    fun `a refused reorder goes back and is reported`(): Unit = runBlocking {
        val (model, source) = loaded()
        source.failMoves = GitHubApiError.MissingScopes(listOf("project"))
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.moveFailures.first() } }
        model.moveTo("E", "todo", null)
        assertEquals(GitHubApiError.MissingScopes(listOf("project")), failure.await())
        val state = model.waitFor { s -> s.items.map { it.id } == listOf("A", "B", "C", "D", "E") }
        assertEquals("deleted-option", state.items.last().optionId("F_status"))
    }

    @Test
    fun `a sorted view isn't reordered`() {
        val (model, source) = loaded()
        model.setSort(ViewSort("F_notes", descending = false))
        model.waitFor { it.settings?.sort != null }
        assertFalse(model.state.value.canReorder)
        model.reorder("D", "A")
        assertEquals(listOf("A", "B", "C", "D", "E"), model.state.value.items.map { it.id })
        assertTrue(source.positions.isEmpty())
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
    fun `choosing a project remembers it and loads its views`(): Unit = runBlocking {
        val (model, source) = loaded()
        model.selectProject(personal)
        val state = withTimeout(5_000) { model.state.first { !it.loading && it.project == personal } }
        assertEquals("P2", source.remembered)
        assertEquals(listOf(ProjectViews.LOCAL_VIEW_ID), state.views.map { it.id })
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

    @Test
    fun `a quiet refresh shows what changed on GitHub, without loading`() {
        val (model, source) = loaded()
        source.changedItems = items.drop(1)
        model.refreshQuietly()
        val state = model.waitFor { it.items.size == items.size - 1 }
        assertEquals(items.drop(1).map { it.id }, state.items.map { it.id })
    }

    @Test
    fun `a quiet refresh waits while a change is on its way to GitHub`() {
        val (model, source) = loaded()
        val gate = CompletableDeferred<Unit>()
        source.moveGate = gate
        val first = items.first()
        model.move(first.id, "done")
        val requests = source.itemsRequests.size
        source.changedItems = items
        model.refreshQuietly()
        Thread.sleep(200)
        assertEquals("no read while the move is pending", requests, source.itemsRequests.size)
        assertEquals("done", (model.state.value.items.first { it.id == first.id }.values["F_status"] as FieldValue.SingleSelect).optionId)
        gate.complete(Unit)
        runBlocking { withTimeout(5_000) { while (source.moves.isEmpty()) kotlinx.coroutines.delay(5) } }
        Thread.sleep(50)
        source.changedItems = items.map { if (it.id == first.id) it.withValue("F_status", FieldValue.SingleSelect("done")) else it }
        model.refreshQuietly()
        runBlocking { withTimeout(5_000) { while (source.itemsRequests.size == requests) kotlinx.coroutines.delay(5) } }
    }
}
