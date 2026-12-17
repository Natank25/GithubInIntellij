package io.github.natank25.projects.board

import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.ViewSort

/**
 * What a view shows. The saved settings and the ones being changed are compared as values: a view is modified
 * when they differ. [columns] are the visible field ids as GitHub lists them (empty: every field the table can show).
 */
data class ViewSettings(
    val layout: ProjectLayout,
    val filter: String,
    val columns: List<String>,
    /** The board's columns: a single-select field. */
    val columnFieldId: String?,
    /** The table's groups. */
    val groupByFieldId: String?,
    val sort: ViewSort?,
) {
    /** The part GitHub can't save, kept in the IDE for the view. */
    val local: LocalViewSettings get() = LocalViewSettings(columnFieldId, groupByFieldId, sort)

    companion object {
        /** The view's settings: GitHub's, with [local] (saved in the IDE) in place of GitHub's columns field, grouping and sort. */
        fun of(view: ProjectView, local: LocalViewSettings?): ViewSettings = ViewSettings(
            layout = if (view.layout == ViewLayout.BOARD) ProjectLayout.BOARD else ProjectLayout.TABLE,
            filter = view.filter,
            columns = view.visibleFieldIds,
            columnFieldId = if (local != null) local.columnFieldId else view.columnFieldIds.firstOrNull(),
            groupByFieldId = if (local != null) local.groupByFieldId else view.groupByFieldIds.firstOrNull(),
            sort = if (local != null) local.sort else view.sortBy.firstOrNull(),
        )
    }
}

/** A view's board columns field, grouping and sort as saved in the IDE (null: none). */
data class LocalViewSettings(val columnFieldId: String?, val groupByFieldId: String?, val sort: ViewSort?) {
    /** "column=F_1;group=;sort=F_2:desc". Field ids are GitHub node ids, without ';', '=' or ':'. */
    fun encode(): String =
        "column=${columnFieldId.orEmpty()};group=${groupByFieldId.orEmpty()};sort=${sort?.let { "${it.fieldId}:${if (it.descending) "desc" else "asc"}" }.orEmpty()}"

    companion object {
        fun decode(text: String?): LocalViewSettings? {
            val parts = text?.split(';')?.mapNotNull { part -> part.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }?.toMap()
                ?: return null
            if (parts.keys != setOf("column", "group", "sort")) return null
            val sort = parts.getValue("sort").takeIf { it.isNotEmpty() }?.split(':')?.takeIf { it.size == 2 }
                ?.let { ViewSort(it[0], it[1] == "desc") }
            return LocalViewSettings(parts.getValue("column").ifEmpty { null }, parts.getValue("group").ifEmpty { null }, sort)
        }
    }
}

/** What Save sends to GitHub: the layout only when it changed (a roadmap shown as a table stays a roadmap). */
data class ViewUpdate(val layout: ViewLayout?, val filter: String, val visibleFieldIds: List<String>)

object ProjectViews {
    /** Stands in for the views of a project that has none on GitHub; it can't be saved. */
    const val LOCAL_VIEW_ID = "local"

    fun localView() = ProjectView(LOCAL_VIEW_ID, 0, "", ViewLayout.TABLE, emptyList())

    /** The view's settings to send to GitHub, or null when nothing GitHub stores has changed. */
    fun update(saved: ViewSettings, current: ViewSettings): ViewUpdate? {
        val layoutChanged = saved.layout != current.layout
        if (!layoutChanged && saved.filter == current.filter && saved.columns == current.columns) return null
        val layout = if (layoutChanged) if (current.layout == ProjectLayout.BOARD) ViewLayout.BOARD else ViewLayout.TABLE else null
        return ViewUpdate(layout, current.filter.trim(), current.columns)
    }

    /** [view] as GitHub has it after [update] was saved. */
    fun applied(view: ProjectView, update: ViewUpdate): ProjectView =
        view.copy(layout = update.layout ?: view.layout, filter = update.filter, visibleFieldIds = update.visibleFieldIds)

    /** Clicking a column header: ascending, then descending, then no sort. */
    fun nextSort(current: ViewSort?, fieldId: String): ViewSort? = when {
        current?.fieldId != fieldId -> ViewSort(fieldId, descending = false)
        !current.descending -> ViewSort(fieldId, descending = true)
        else -> null
    }
}
