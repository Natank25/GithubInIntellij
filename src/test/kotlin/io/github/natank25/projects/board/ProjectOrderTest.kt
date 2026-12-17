package io.github.natank25.projects.board

import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.projects.board.ProjectOrder.Drop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProjectOrderTest {
    private fun items(vararg ids: String) = ids.map { ProjectItem(it, ItemContent.DraftItem(it)) }
    private fun List<ProjectItem>.ids() = map { it.id }

    /** A column showing A, C, E: B and D are in the project but filtered out or in other columns. */
    private val column = items("A", "C", "E")
    private val project = items("A", "B", "C", "D", "E")

    @Test
    fun `within a column, the card now above it`() {
        assertEquals("to the top", Drop(null), ProjectOrder.drop(column, "E", 0))
        assertEquals("to the middle", Drop("A"), ProjectOrder.drop(column, "E", 1))
        assertEquals("to the bottom", Drop("E"), ProjectOrder.drop(column, "A", 3))
        assertEquals("down by one", Drop("C"), ProjectOrder.drop(column, "A", 2))
    }

    @Test
    fun `dropping where the card already is does nothing`() {
        assertNull(ProjectOrder.drop(column, "C", 1))
        assertNull(ProjectOrder.drop(column, "C", 2))
        assertNull(ProjectOrder.drop(column, "E", 3))
    }

    @Test
    fun `from another column, between two cards or at either end`() {
        assertEquals(Drop("A"), ProjectOrder.drop(column, "X", 1))
        assertEquals(Drop(null), ProjectOrder.drop(column, "X", 0))
        assertEquals(Drop("E"), ProjectOrder.drop(column, "X", 3))
    }

    @Test
    fun `the project's order puts the item right after the card, whatever lies between`() {
        assertEquals(listOf("A", "E", "B", "C", "D"), ProjectOrder.moved(project, "E", "A").ids())
        assertEquals(listOf("E", "A", "B", "C", "D"), ProjectOrder.moved(project, "E", null).ids())
        assertEquals(listOf("B", "C", "D", "E", "A"), ProjectOrder.moved(project, "A", "E").ids())
        assertEquals("unknown card: unchanged", project.ids(), ProjectOrder.moved(project, "A", "Z").ids())
        assertEquals("D", ProjectOrder.above(project, "E"))
        assertNull(ProjectOrder.above(project, "A"))
    }
}
