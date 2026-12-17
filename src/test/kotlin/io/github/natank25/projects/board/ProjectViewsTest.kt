package io.github.natank25.projects.board

import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.ViewSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectViewsTest {
    private val view = ProjectView("V", 1, "Mine", ViewLayout.ROADMAP, listOf("F_title", "F_due"), "assignee:@me",
        groupByFieldIds = listOf("F_status"), columnFieldIds = listOf("F_prio"), sortBy = listOf(ViewSort("F_due", true)))

    @Test
    fun `settings from GitHub, or from the IDE for what GitHub can't save`() {
        assertEquals(ViewSettings(ProjectLayout.TABLE, "assignee:@me", listOf("F_title", "F_due"), "F_prio", "F_status", ViewSort("F_due", true)),
            ViewSettings.of(view, null))
        val local = ViewSettings.of(view, LocalViewSettings(null, "F_other", null))
        assertNull(local.columnFieldId)
        assertEquals("F_other", local.groupByFieldId)
        assertNull(local.sort)
        assertEquals(ProjectLayout.BOARD, ViewSettings.of(view.copy(layout = ViewLayout.BOARD), null).layout)
    }

    @Test
    fun `IDE settings are written and read back`() {
        val settings = LocalViewSettings("F_prio", null, ViewSort("F_due", descending = true))
        assertEquals("column=F_prio;group=;sort=F_due:desc", settings.encode())
        assertEquals(settings, LocalViewSettings.decode(settings.encode()))
        assertEquals(LocalViewSettings(null, null, null), LocalViewSettings.decode(LocalViewSettings(null, null, null).encode()))
        assertNull(LocalViewSettings.decode(null))
        assertNull(LocalViewSettings.decode("garbage"))
    }

    @Test
    fun `Save sends the filter and columns, and the layout only when it changed`() {
        val saved = ViewSettings.of(view, null)
        assertNull(ProjectViews.update(saved, saved.copy(groupByFieldId = null, sort = null)))
        assertEquals("a roadmap shown as a table stays a roadmap", ViewUpdate(null, "label:bug", listOf("F_title", "F_due")),
            ProjectViews.update(saved, saved.copy(filter = " label:bug ")))
        val toBoard = ProjectViews.update(saved, saved.copy(layout = ProjectLayout.BOARD))!!
        assertEquals(ViewLayout.BOARD, toBoard.layout)
        assertEquals(view.copy(layout = ViewLayout.BOARD), ProjectViews.applied(view, toBoard))
    }

    @Test
    fun `header clicks sort ascending, descending, then not`() {
        val asc = ProjectViews.nextSort(null, "F_a")
        assertEquals(ViewSort("F_a", false), asc)
        assertEquals(ViewSort("F_a", true), ProjectViews.nextSort(asc, "F_a"))
        assertNull(ProjectViews.nextSort(ViewSort("F_a", true), "F_a"))
        assertEquals(ViewSort("F_b", false), ProjectViews.nextSort(ViewSort("F_a", true), "F_b"))
    }
}
