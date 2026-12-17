package io.github.natank25.projects.board

import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectIteration
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.projects.board.FieldEditing.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FieldEditingTest {
    private val text = ProjectField.Text("F_t", "Notes")
    private val number = ProjectField.Number("F_n", "Estimate")
    private val date = ProjectField.Date("F_d", "Due")

    @Test
    fun `numbers, with a dot or a comma for decimals`() {
        assertEquals(Parsed.Value(FieldValue.Number(3.0)), FieldEditing.parse(number, " 3 "))
        assertEquals(Parsed.Value(FieldValue.Number(2.5)), FieldEditing.parse(number, "2,5"))
        assertEquals(Parsed.Value(FieldValue.Number(-0.25)), FieldEditing.parse(number, "-0.25"))
        assertEquals("a comma with a dot separates thousands", Parsed.Value(FieldValue.Number(1234.5)), FieldEditing.parse(number, "1,234.5"))
        assertEquals(Parsed.Invalid.NUMBER, FieldEditing.parse(number, "three"))
        assertEquals(Parsed.Invalid.NUMBER, FieldEditing.parse(number, "Infinity"))
    }

    @Test
    fun `dates as year-month-day`() {
        assertEquals(Parsed.Value(FieldValue.Date(LocalDate.of(2026, 12, 24))), FieldEditing.parse(date, "2026-12-24"))
        assertEquals(Parsed.Invalid.DATE, FieldEditing.parse(date, "24/12/2026"))
        assertEquals(Parsed.Invalid.DATE, FieldEditing.parse(date, "2026-02-30"))
    }

    @Test
    fun `blank clears, text is kept as typed`() {
        assertEquals(Parsed.Value(null), FieldEditing.parse(text, "  "))
        assertEquals(Parsed.Value(null), FieldEditing.parse(number, ""))
        assertEquals(Parsed.Value(FieldValue.Text(" two words ")), FieldEditing.parse(text, " two words "))
    }

    @Test
    fun `editors start from the value as it would be typed`() {
        val item = ProjectItem("A", ItemContent.DraftItem("x"), mapOf(
            "F_t" to FieldValue.Text("hi"), "F_n" to FieldValue.Number(3.0), "F_d" to FieldValue.Date(LocalDate.of(2026, 1, 5)),
        ))
        assertEquals("hi", FieldEditing.editText(item, text))
        assertEquals("3", FieldEditing.editText(item, number))
        assertEquals("2026-01-05", FieldEditing.editText(item, date))
        assertEquals("", FieldEditing.editText(item, ProjectField.Text("other", "Other")))
    }

    @Test
    fun `which fields are edited, and how`() {
        assertTrue(FieldEditing.isTyped(date))
        assertFalse(FieldEditing.isTyped(ProjectField.SingleSelect("F_s", "Status", emptyList())))
        assertTrue(FieldEditing.isEditable(ProjectField.MultiSelect("F_m", "Areas", emptyList())))
        assertFalse(FieldEditing.isEditable(ProjectField.BuiltIn("F_l", "Labels", "LABELS")))
    }

    @Test
    fun `iterations, current and upcoming by start, then completed, latest first`() {
        fun it(id: String, start: String) = ProjectIteration(id, id, LocalDate.parse(start), 14)
        val field = ProjectField.Iteration("F_i", "Sprint", listOf(it("s4", "2027-01-11"), it("s3", "2026-12-28")),
            listOf(it("s1", "2026-11-30"), it("s2", "2026-12-14")))
        assertEquals(listOf("s3", "s4", "s2", "s1"), FieldEditing.iterationChoices(field).map { it.id })
        assertEquals(FieldValue.Iteration("s3", "s3", LocalDate.parse("2026-12-28"), 14), FieldEditing.value(field.iterations[1]))
    }

    @Test
    fun `multi-select values in the field's order, none clears`() {
        val field = ProjectField.MultiSelect("F_m", "Areas", listOf(
            ProjectOption("ui", "UI", OptionColor.BLUE, null), ProjectOption("api", "API", OptionColor.RED, null)))
        assertEquals(FieldValue.MultiSelect(listOf("ui", "api")), FieldEditing.multiSelect(field, setOf("api", "ui")))
        assertNull(FieldEditing.multiSelect(field, emptySet()))
        assertNull("unknown options are dropped", FieldEditing.multiSelect(field, setOf("gone")))
    }
}
