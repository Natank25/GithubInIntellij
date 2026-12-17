package io.github.natank25.projects.board

import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ViewSort
import io.github.natank25.ui.DateTexts
import java.math.BigDecimal
import java.time.Instant

/** A group of the table's rows: [title] null for the items without a value; [option] when grouped by a single-select field. */
data class ItemGroup(val key: String?, val title: String?, val option: ProjectOption?, val items: List<ProjectItem>)

/** How the project tab shows the items. */
enum class ProjectLayout { BOARD, TABLE }

/** The table's columns, cell texts and sort orders; no Swing, so it is tested on its own. */
object ProjectTable {
    /** GitHub's own fields the table can show from the item's content; the others (reviewers, linked pull requests, ...) are left out. */
    val SHOWN_BUILT_INS = setOf("TITLE", "ASSIGNEES", "LABELS", "MILESTONE", "REPOSITORY", "CREATED", "UPDATED", "CLOSED")

    /** Stands in for the title when the project's fields don't include it. */
    val FALLBACK_TITLE = ProjectField.BuiltIn("title", "Title", "TITLE")

    fun isTitle(field: ProjectField) = field is ProjectField.BuiltIn && field.type == "TITLE"

    /** Whether the table can show [field] at all. */
    fun isShowable(field: ProjectField) = field !is ProjectField.BuiltIn || field.type in SHOWN_BUILT_INS

    /** The fields that can be columns, title first, in the project's order. */
    fun available(fields: List<ProjectField>): List<ProjectField> {
        val title = fields.firstOrNull(::isTitle) ?: FALLBACK_TITLE
        return listOf(title) + fields.filter { isShowable(it) && !isTitle(it) }
    }

    /**
     * The columns for a view's visible field ids [ids]; without any, every field the table can show. The title is
     * always first; ids of fields that no longer exist, or that the table can't show, are dropped.
     */
    fun columns(fields: List<ProjectField>, ids: List<String>): List<ProjectField> {
        val available = available(fields)
        if (ids.isEmpty()) return available
        val byId = available.associateBy { it.id }
        val title = available.first()
        return listOf(title) + ids.mapNotNull { byId[it] }.filter { it != title }.distinct()
    }

    /** [ids] as GitHub stores a view's visible fields: the title's id first when the project has one. */
    fun withTitle(fields: List<ProjectField>, ids: List<String>): List<String> {
        val title = fields.firstOrNull(::isTitle)?.id ?: return ids.distinct()
        return (listOf(title) + ids).distinct()
    }

    /** [items] sorted by [sort] (stable; items without a value last in both directions), or as they are without one. */
    fun sorted(items: List<ProjectItem>, fields: List<ProjectField>, sort: ViewSort?): List<ProjectItem> {
        val field = sort?.let { s -> fields.firstOrNull { it.id == s.fieldId } } ?: return items
        return items.sortedWith(comparator(field, sort.descending))
    }

    /**
     * The table's groups by [field], in the field's order (options as listed, iterations by start, other values by
     * their text), the items without a value last; each keeps its items' order.
     */
    fun groups(items: List<ProjectItem>, field: ProjectField, dates: DateTexts): List<ItemGroup> {
        val byKey = LinkedHashMap<Any?, MutableList<ProjectItem>>()
        for (item in items) byKey.getOrPut(groupKey(item, field, dates)) { mutableListOf() }.add(item)
        val order = comparator(field)
        return byKey.entries.sortedWith { a, b -> order.compare(a.value.first(), b.value.first()) }.map { (key, members) ->
            val option = (field as? ProjectField.SingleSelect)?.options?.firstOrNull { it.id == key }
            ItemGroup(key?.toString(), if (key == null) null else option?.name ?: text(members.first(), field, dates), option, members)
        }
    }

    private fun groupKey(item: ProjectItem, field: ProjectField, dates: DateTexts): Any? = when (val value = item.values[field.id]) {
        is FieldValue.SingleSelect -> value.optionId.takeIf { id -> (field as? ProjectField.SingleSelect)?.options?.any { it.id == id } == true }
        is FieldValue.Iteration -> value.iterationId
        else -> text(item, field, dates).ifEmpty { null }
    }

    /** The cell's text: values as GitHub shows them; GitHub's own fields from the item's content. */
    fun text(item: ProjectItem, field: ProjectField, dates: DateTexts): String {
        val value = item.values[field.id]
        return when (field) {
            is ProjectField.Text -> (value as? FieldValue.Text)?.text.orEmpty()
            is ProjectField.Number -> (value as? FieldValue.Number)?.let { formatNumber(it.number) }.orEmpty()
            is ProjectField.Date -> (value as? FieldValue.Date)?.let { dates.date(it.date) }.orEmpty()
            is ProjectField.SingleSelect -> (value as? FieldValue.SingleSelect)?.let { v -> field.options.firstOrNull { it.id == v.optionId }?.name }.orEmpty()
            is ProjectField.MultiSelect -> multiSelectNames(field, value).joinToString(", ")
            is ProjectField.Iteration -> (value as? FieldValue.Iteration)?.title.orEmpty()
            is ProjectField.BuiltIn -> builtIn(item, field.type)?.let { if (it is Instant) dates.date(it) else it.toString() }.orEmpty()
        }
    }

    /** [field]'s order, [descending] or not; items without a value come last either way. */
    fun comparator(field: ProjectField, descending: Boolean = false): Comparator<ProjectItem> = keyed(descending) { key(it, field) }

    private fun key(item: ProjectItem, field: ProjectField): Comparable<*>? {
        val value = item.values[field.id]
        return when (field) {
            is ProjectField.Text -> (value as? FieldValue.Text)?.text?.lowercase()
            is ProjectField.Number -> (value as? FieldValue.Number)?.number
            is ProjectField.Date -> (value as? FieldValue.Date)?.date
            is ProjectField.SingleSelect -> (value as? FieldValue.SingleSelect)?.let { v ->
                field.options.indexOfFirst { it.id == v.optionId }.takeIf { it >= 0 }
            }
            is ProjectField.MultiSelect -> multiSelectNames(field, value).takeIf { it.isNotEmpty() }?.joinToString(", ")?.lowercase()
            is ProjectField.Iteration -> (value as? FieldValue.Iteration)?.startDate
            is ProjectField.BuiltIn -> when (val key = builtIn(item, field.type)) {
                is String -> key.lowercase()
                else -> key
            }
        }
    }

    /** 3.0 as "3", 2.50 as "2.5". */
    fun formatNumber(number: Double): String =
        if (number.isFinite()) BigDecimal.valueOf(number).stripTrailingZeros().toPlainString() else number.toString()

    /** The chosen options' names, in the field's option order (as GitHub lists them). */
    private fun multiSelectNames(field: ProjectField.MultiSelect, value: FieldValue?): List<String> {
        val ids = (value as? FieldValue.MultiSelect)?.optionIds.orEmpty().toSet()
        return field.options.filter { it.id in ids }.map { it.name }
    }

    /** A built-in field's value: a non-empty String, an Instant, or null. */
    private fun builtIn(item: ProjectItem, type: String): Comparable<*>? {
        val content = item.content
        val issue = (content as? ItemContent.IssueItem)?.issue
        val text: String? = when (type) {
            "TITLE" -> content.title
            "ASSIGNEES" -> issue?.assignees?.joinToString(", ") { it.login }
            "LABELS" -> issue?.labels?.joinToString(", ") { it.name }
            "MILESTONE" -> issue?.milestone?.title
            "REPOSITORY" -> BoardState.repositoryOf(item)
            "CREATED" -> return issue?.createdAt
            "UPDATED" -> return issue?.updatedAt
            "CLOSED" -> return issue?.closedAt
            else -> null
        }
        return text?.takeIf { it.isNotEmpty() }
    }

    @Suppress("UNCHECKED_CAST")
    private fun keyed(descending: Boolean, key: (ProjectItem) -> Comparable<*>?): Comparator<ProjectItem> = Comparator { a, b ->
        val x = key(a) as Comparable<Any>?
        val y = key(b) as Comparable<Any>?
        when {
            x == null && y == null -> 0
            x == null -> 1
            y == null -> -1
            descending -> y.compareTo(x)
            else -> x.compareTo(y)
        }
    }
}
