package io.github.natank25.api.model

import java.time.LocalDate

/** A GitHub Project (v2). */
data class ProjectSummary(val id: String, val number: Int, val title: String, val url: String)

enum class OptionColor { GRAY, BLUE, GREEN, YELLOW, ORANGE, RED, PINK, PURPLE }

data class ProjectOption(val id: String, val name: String, val color: OptionColor, val description: String?)

/** One iteration of an iteration field; it lasts [duration] days from [startDate]. */
data class ProjectIteration(val id: String, val title: String, val startDate: LocalDate, val duration: Int) {
    val endDate: LocalDate get() = startDate.plusDays(duration.toLong())
}

/** A field of a project, in the project's order. */
sealed interface ProjectField {
    val id: String
    val name: String

    data class Text(override val id: String, override val name: String) : ProjectField
    data class Number(override val id: String, override val name: String) : ProjectField
    data class Date(override val id: String, override val name: String) : ProjectField

    /** A single-select field such as "Status"; its options are the board's columns. */
    data class SingleSelect(override val id: String, override val name: String, val options: List<ProjectOption>) : ProjectField
    data class MultiSelect(override val id: String, override val name: String, val options: List<ProjectOption>) : ProjectField

    /** [iterations] are the current and upcoming ones, [completed] the past ones. */
    data class Iteration(
        override val id: String,
        override val name: String,
        val iterations: List<ProjectIteration>,
        val completed: List<ProjectIteration>,
    ) : ProjectField

    /**
     * One of GitHub's own fields, read from the item's content: [type] is GitHub's `ProjectV2FieldType` (TITLE,
     * ASSIGNEES, LABELS, MILESTONE, REPOSITORY, ...).
     */
    data class BuiltIn(override val id: String, override val name: String, val type: String) : ProjectField
}

typealias SingleSelectField = ProjectField.SingleSelect

/** An item's value in one of the project's own fields (built-in fields are read from the content). */
sealed interface FieldValue {
    data class Text(val text: String) : FieldValue
    data class Number(val number: Double) : FieldValue
    data class Date(val date: LocalDate) : FieldValue
    data class SingleSelect(val optionId: String) : FieldValue
    data class MultiSelect(val optionIds: List<String>) : FieldValue
    data class Iteration(val iterationId: String, val title: String, val startDate: LocalDate, val duration: Int) : FieldValue
}

enum class ViewLayout { BOARD, TABLE, ROADMAP, UNKNOWN }

/** A view's sort: by the field [fieldId], [descending] or not. */
data class ViewSort(val fieldId: String, val descending: Boolean)

/**
 * One of the project's saved views on GitHub: [visibleFieldIds] are its columns in its order, [filter] is in the
 * website's filter syntax, [groupByFieldIds] group a table's rows and [columnFieldIds] are a board's columns
 * (GitHub's `verticalGroupByFields`).
 */
data class ProjectView(
    val id: String,
    val number: Int,
    val name: String,
    val layout: ViewLayout,
    val visibleFieldIds: List<String>,
    val filter: String = "",
    val groupByFieldIds: List<String> = emptyList(),
    val columnFieldIds: List<String> = emptyList(),
    val sortBy: List<ViewSort> = emptyList(),
)

/** An item of the project: its content and its values, by field id (a field without a value is missing). */
data class ProjectItem(val id: String, val content: ItemContent, val values: Map<String, FieldValue> = emptyMap()) {
    /** The option set in the single-select field [fieldId], or null. */
    fun optionId(fieldId: String): String? = (values[fieldId] as? FieldValue.SingleSelect)?.optionId

    /** A copy with [value] in [fieldId], or without a value there when [value] is null. */
    fun withValue(fieldId: String, value: FieldValue?): ProjectItem =
        copy(values = if (value == null) values - fieldId else values + (fieldId to value))
}

sealed interface ItemContent {
    val title: String

    /** [repository] is "owner/name". */
    data class IssueItem(val issue: Issue, val repository: String) : ItemContent {
        override val title get() = issue.title
    }

    data class PullRequestItem(
        val number: Int,
        override val title: String,
        val url: String,
        val state: PullRequestState,
        val isDraft: Boolean,
        val author: Actor?,
        val repository: String,
        /** The pull request's node id; empty in items built without one. */
        val id: String = "",
    ) : ItemContent

    data class DraftItem(override val title: String) : ItemContent
}

