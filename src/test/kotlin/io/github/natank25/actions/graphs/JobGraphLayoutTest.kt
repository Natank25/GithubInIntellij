package io.github.natank25.actions.graphs

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JobGraphLayoutTest {
    private fun job(id: Long, name: String) = WorkflowJob(id, name, RunState.SUCCESS, null, null, "", emptyList())

    private val file = listOf(
        FileJob("build", null, emptyList(), false, null),
        FileJob("test", null, listOf("build"), true, null),
        FileJob("lint", null, listOf("build"), false, null),
        FileJob("deploy", null, listOf("test", "lint"), false, null),
    )
    private val graph = JobGraph.of(file, listOf(job(1, "build"), job(2, "test (a)"), job(3, "test (b)"), job(4, "lint"), job(5, "deploy")))

    @Test
    fun `one column per layer, left to right, centred on the tallest, with an edge per need`() {
        val layout = JobGraphLayout.of(graph, emptySet())
        val build = layout.boxes.getValue("build")
        val test = layout.boxes.getValue("test")
        val lint = layout.boxes.getValue("lint")
        val deploy = layout.boxes.getValue("deploy")
        assertTrue(build.x < test.x && test.x == lint.x && lint.x < deploy.x)
        assertTrue("test above lint", test.y < lint.y)
        val middle = (test.y + lint.y + lint.height) / 2
        assertEquals("a single card is centred on the taller column", middle.toDouble(), (build.y + build.height / 2).toDouble(), 1.0)
        assertEquals(setOf("build" to "test", "build" to "lint", "test" to "deploy", "lint" to "deploy"), layout.edges.toSet())
        assertEquals(layout.boxes.values.maxOf { it.x + it.width } + JobGraphLayout.MARGIN, layout.width)
    }

    @Test
    fun `an expanded group lists its legs and grows`() {
        val collapsed = JobGraphLayout.of(graph, emptySet()).boxes.getValue("test")
        val layout = JobGraphLayout.of(graph, setOf("test", "build"))
        val test = layout.boxes.getValue("test")
        assertEquals(listOf(2L, 3L), test.legs)
        assertTrue(test.height > collapsed.height)
        assertEquals("not a group: no legs", emptyList<Long>(), layout.boxes.getValue("build").legs)
        val lint = layout.boxes.getValue("lint")
        assertTrue("cards below move down", lint.y >= test.y + test.height)
        assertNull("the header isn't a leg", test.legAt(test.y + 10))
        assertEquals(3L, test.legAt(test.y + JobGraphLayout.NODE_HEIGHT + JobGraphLayout.LEG_HEIGHT + 5))
    }

    @Test
    fun `hits and empty graphs`() {
        val layout = JobGraphLayout.of(graph, emptySet())
        val deploy = layout.boxes.getValue("deploy")
        assertEquals("deploy", layout.nodeAt(deploy.x + 5, deploy.y + 5)?.key)
        assertNull(layout.nodeAt(0, 0))
        assertFalse(deploy.contains(deploy.x + deploy.width, deploy.y))
        val empty = JobGraphLayout.of(JobGraph.of(null, emptyList()), emptySet())
        assertEquals(0, empty.width)
        assertEquals(0, empty.height)
    }
}
