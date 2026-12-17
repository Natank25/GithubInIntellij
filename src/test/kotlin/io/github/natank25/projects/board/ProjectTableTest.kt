package io.github.natank25.projects.board

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectIteration
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ViewSort
import io.github.natank25.ui.DateTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale

class ProjectTableTest {
    private val dates = DateTexts(Locale.US, true, Clock.fixed(Instant.parse("2026-12-17T12:00:00Z"), ZoneOffset.UTC))
    private val title = ProjectField.BuiltIn("F_title", "Title", "TITLE")
    private val reviewers = ProjectField.BuiltIn("F_rev", "Reviewers", "REVIEWERS")
    private val labels = ProjectField.BuiltIn("F_labels", "Labels", "LABELS")
    private val status = ProjectField.SingleSelect("F_status", "Status",
        listOf(ProjectOption("todo", "Todo", OptionColor.GRAY, null), ProjectOption("done", "Done", OptionColor.GREEN, null)))
    private val estimate = ProjectField.Number("F_est", "Estimate")
    private val due = ProjectField.Date("F_due", "Due")
    private val areas = ProjectField.MultiSelect("F_areas", "Areas",
        listOf(ProjectOption("ui", "UI", OptionColor.BLUE, null), ProjectOption("api", "API", OptionColor.RED, null)))
    private val sprint = ProjectField.Iteration("F_sprint", "Sprint", listOf(ProjectIteration("s2", "Sprint 2", LocalDate.of(2026, 12, 14), 14)), emptyList())
    private val notes = ProjectField.Text("F_notes", "Notes")
    private val fields = listOf(status, title, reviewers, labels, estimate, due, areas, sprint, notes)

    private fun issue(number: Int, title: String) = ItemContent.IssueItem(
        Issue("I_$number", number, title, IssueState.OPEN, null, "u", null, Instant.parse("2026-12-01T10:00:00Z"),
            Instant.EPOCH, null, listOf(Label("L", "bug", "fff", null)), listOf(Actor("mona", "", "")),
            Milestone("M", 1, "v1", null), 0),
        "octo/hello",
    )

    private val a = ProjectItem("A", issue(1, "beta"), mapOf(
        "F_status" to FieldValue.SingleSelect("done"), "F_est" to FieldValue.Number(3.0), "F_due" to FieldValue.Date(LocalDate.of(2026, 12, 24)),
        "F_areas" to FieldValue.MultiSelect(listOf("api", "ui")), "F_sprint" to FieldValue.Iteration("s2", "Sprint 2", LocalDate.of(2026, 12, 14), 14),
        "F_notes" to FieldValue.Text("On Linux"),
    ))
    private val b = ProjectItem("B", issue(2, "Alpha"), mapOf("F_status" to FieldValue.SingleSelect("todo"), "F_est" to FieldValue.Number(2.5)))
    private val c = ProjectItem("C", ItemContent.DraftItem("gamma"))

    @Test
    fun `columns come from the view's visible fields, else every field the table can show`() {
        assertEquals(listOf(title, status, labels, estimate, due, areas, sprint, notes), ProjectTable.columns(fields, emptyList()))
        assertEquals("title first, unknown and unshowable fields dropped", listOf(title, due, status),
            ProjectTable.columns(fields, listOf("F_due", "F_title", "F_rev", "gone", "F_status", "F_due")))
        assertEquals("a project without a title field still has one", listOf(ProjectTable.FALLBACK_TITLE, status),
            ProjectTable.columns(listOf(status), emptyList()))
        assertFalse(ProjectTable.isShowable(reviewers))
        assertEquals(listOf("F_title", "F_due"), ProjectTable.withTitle(fields, listOf("F_due", "F_title")))
    }

    @Test
    fun `groups in the field's order, items without a value last`() {
        val groups = ProjectTable.groups(listOf(c, a, b), status, dates)
        assertEquals(listOf("todo", "done", null), groups.map { it.key })
        assertEquals(listOf("Todo", "Done", null), groups.map { it.title })
        assertEquals(OptionColor.GREEN, groups[1].option?.color)
        assertEquals(listOf(listOf("B"), listOf("A"), listOf("C")), groups.map { g -> g.items.map { it.id } })
        assertEquals(listOf("2.5", "3", null), ProjectTable.groups(listOf(c, a, b), estimate, dates).map { it.title })
    }

    @Test
    fun `sorting by a view's sort, both ways, empty values last`() {
        assertEquals(listOf("A", "B", "C"), ProjectTable.sorted(listOf(c, b, a), fields, ViewSort("F_est", descending = true)).map { it.id })
        assertEquals(listOf("B", "A", "C"), ProjectTable.sorted(listOf(c, b, a), fields, ViewSort("F_est", descending = false)).map { it.id })
        assertEquals(listOf("C", "B", "A"), ProjectTable.sorted(listOf(c, b, a), fields, null).map { it.id })
        assertEquals("an unknown field leaves the order", listOf("C", "B", "A"), ProjectTable.sorted(listOf(c, b, a), fields, ViewSort("gone", false)).map { it.id })
    }

    @Test
    fun `cell texts per kind of field`() {
        assertEquals("Done", ProjectTable.text(a, status, dates))
        assertEquals("3", ProjectTable.text(a, estimate, dates))
        assertEquals("2.5", ProjectTable.text(b, estimate, dates))
        assertEquals("Dec 24, 2026", ProjectTable.text(a, due, dates))
        assertEquals("UI, API", ProjectTable.text(a, areas, dates))
        assertEquals("Sprint 2", ProjectTable.text(a, sprint, dates))
        assertEquals("On Linux", ProjectTable.text(a, notes, dates))
        assertEquals("bug", ProjectTable.text(a, labels, dates))
        assertEquals("mona", ProjectTable.text(a, ProjectField.BuiltIn("x", "Assignees", "ASSIGNEES"), dates))
        assertEquals("v1", ProjectTable.text(a, ProjectField.BuiltIn("x", "Milestone", "MILESTONE"), dates))
        assertEquals("octo/hello", ProjectTable.text(a, ProjectField.BuiltIn("x", "Repository", "REPOSITORY"), dates))
        assertEquals("Dec 1, 2026", ProjectTable.text(a, ProjectField.BuiltIn("x", "Created", "CREATED"), dates))
        assertEquals("", ProjectTable.text(c, notes, dates))
        assertEquals("", ProjectTable.text(c, labels, dates))
    }

    @Test
    fun `sorting per kind of field, empty values last in their order`() {
        fun sorted(field: ProjectField) = listOf(c, a, b).sortedWith(ProjectTable.comparator(field)).map { it.id }
        assertEquals(listOf("B", "A", "C"), sorted(title))
        assertEquals("option order, not name", listOf("B", "A", "C"), sorted(status))
        assertEquals(listOf("B", "A", "C"), sorted(estimate))
        assertEquals(listOf("A", "C", "B"), sorted(due))
        assertEquals(listOf("A", "C", "B"), sorted(sprint))
        assertEquals(listOf("A", "B", "C"), sorted(labels))
    }

    @Test
    fun `numbers without a trailing zero`() {
        assertEquals("3", ProjectTable.formatNumber(3.0))
        assertEquals("0.1", ProjectTable.formatNumber(0.1))
        assertEquals("-12.75", ProjectTable.formatNumber(-12.75))
        assertEquals("1000000", ProjectTable.formatNumber(1e6))
    }
}
