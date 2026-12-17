package io.github.natank25.projects.board

import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectIteration
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** Editing an item's value in one of the project's own fields: what the editors show and how typed text is read. */
object FieldEditing {
    /** The result of reading typed text: a value (null clears the field), or why it can't be one. */
    sealed interface Parsed {
        data class Value(val value: FieldValue?) : Parsed
        enum class Invalid : Parsed { NUMBER, DATE }
    }

    /** Text, number, date, single and multi select, iteration; GitHub's own fields are edited elsewhere (or not at all). */
    fun isEditable(field: ProjectField): Boolean = field !is ProjectField.BuiltIn

    /** Whether [field] is edited by typing (text, number, date) rather than by picking. */
    fun isTyped(field: ProjectField): Boolean = field is ProjectField.Text || field is ProjectField.Number || field is ProjectField.Date

    /** The text a typed editor starts with: the value as it would be typed (dates as 2026-12-24). */
    fun editText(item: ProjectItem, field: ProjectField): String = when (val value = item.values[field.id]) {
        is FieldValue.Text -> value.text
        is FieldValue.Number -> ProjectTable.formatNumber(value.number)
        is FieldValue.Date -> value.date.toString()
        else -> ""
    }

    /** Reads [text] typed for [field]; blank clears the value. */
    fun parse(field: ProjectField, text: String): Parsed {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return Parsed.Value(null)
        return when (field) {
            is ProjectField.Number -> {
                // "2,5" is read as 2.5 unless the text also has a '.', where the comma separates thousands.
                val normalized = if ('.' in trimmed) trimmed.replace(",", "") else trimmed.replace(',', '.')
                normalized.toDoubleOrNull()?.takeIf { it.isFinite() }?.let { Parsed.Value(FieldValue.Number(it)) } ?: Parsed.Invalid.NUMBER
            }
            is ProjectField.Date -> try {
                Parsed.Value(FieldValue.Date(LocalDate.parse(trimmed)))
            } catch (_: DateTimeParseException) {
                Parsed.Invalid.DATE
            }
            else -> Parsed.Value(FieldValue.Text(text))
        }
    }

    /** The iterations to pick from: current and upcoming ones by start, then completed ones, latest first. */
    fun iterationChoices(field: ProjectField.Iteration): List<ProjectIteration> =
        field.iterations.sortedBy { it.startDate } + field.completed.sortedByDescending { it.startDate }

    fun value(iteration: ProjectIteration): FieldValue = FieldValue.Iteration(iteration.id, iteration.title, iteration.startDate, iteration.duration)

    /** The chosen options of a multi-select field, in the field's order; null (cleared) when none. */
    fun multiSelect(field: ProjectField.MultiSelect, optionIds: Set<String>): FieldValue? =
        field.options.map { it.id }.filter { it in optionIds }.takeIf { it.isNotEmpty() }?.let { FieldValue.MultiSelect(it) }
}
