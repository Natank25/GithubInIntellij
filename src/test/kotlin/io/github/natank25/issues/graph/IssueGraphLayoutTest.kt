package io.github.natank25.issues.graph

import io.github.natank25.issues.graph.IssueGraphTest.Companion.key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueGraphLayoutTest {
    private fun parent(a: Int, b: Int) = GraphEdge(key(a), key(b), EdgeKind.PARENT)
    private fun blocks(a: Int, b: Int) = GraphEdge(key(a), key(b), EdgeKind.BLOCKS)

    private fun assertNoOverlap(layout: GraphLayout) {
        val boxes = layout.boxes.values.toList()
        for (i in boxes.indices) for (j in i + 1 until boxes.size) {
            val a = boxes[i]
            val b = boxes[j]
            val overlap = a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height
            assertFalse("$a overlaps $b", overlap)
        }
        boxes.forEach { assertTrue(it.x >= 0 && it.y >= 0 && it.x + it.width <= layout.width && it.y + it.height <= layout.height) }
    }

    @Test
    fun `parents and blocking issues sit above, edges run from bottom to top`() {
        val edges = listOf(parent(1, 2), parent(1, 3), parent(3, 4), blocks(5, 4), blocks(2, 4))
        val layout = IssueGraphLayout.layout((1..5).map { key(it) }, edges)
        val y = { n: Int -> layout.boxes.getValue(key(n)).y }
        assertTrue(y(1) < y(2) && y(1) < y(3) && y(3) < y(4) && y(5) < y(4) && y(2) < y(4))
        assertNoOverlap(layout)
        assertEquals(edges.size, layout.edges.size)
        layout.edges.forEach { routed ->
            val from = layout.boxes.getValue(routed.edge.from)
            val to = layout.boxes.getValue(routed.edge.to)
            val start = routed.points.first()
            val end = routed.points.last()
            assertTrue(start.y == from.bottom && start.x in from.x until from.x + from.width)
            assertTrue(end.y == to.y && end.x in to.x until to.x + to.width)
        }
        // Three arrows enter 4, at three different points.
        assertEquals(3, layout.edges.filter { it.edge.to == key(4) }.map { it.points.last() }.toSet().size)
        // 1 to 4 skips a layer through a placeholder: 1 → 3 → 4 makes 4 two layers below 1.
        assertTrue(layout.edges.single { it.edge == blocks(2, 4) }.points.size == 2)
    }

    @Test
    fun `a blocking cycle still lays out, and separate groups don't overlap`() {
        val edges = listOf(blocks(1, 2), blocks(2, 3), blocks(3, 1), parent(10, 11))
        val nodes = listOf(1, 2, 3, 10, 11, 20).map { key(it) }
        val layout = IssueGraphLayout.layout(nodes, edges)
        assertEquals(6, layout.boxes.size)
        assertNoOverlap(layout)
        val back = layout.edges.single { layout.boxes.getValue(it.edge.to).y < layout.boxes.getValue(it.edge.from).y }
        val target = layout.boxes.getValue(back.edge.to)
        assertEquals("a reversed edge ends under its target", target.bottom, back.points.last().y)
        assertEquals(key(20), layout.nodeAt(layout.boxes.getValue(key(20)).x + 1, layout.boxes.getValue(key(20)).y + 1))
    }

    @Test
    fun `a long chain and a wide family stay within bounds`() {
        val chain = (1 until 30).map { parent(it, it + 1) }
        val family = (101..140).map { parent(100, it) }
        val layout = IssueGraphLayout.layout(((1..30) + (100..140)).map { key(it) }, chain + family + blocks(5, 120))
        assertEquals(71, layout.boxes.size)
        assertNoOverlap(layout)
        assertEquals(GraphLayout.EMPTY, IssueGraphLayout.layout(emptyList(), emptyList()))
    }
}
