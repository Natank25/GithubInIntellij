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
        boxes.forEach { assertTrue(it.x >= 0 && it.y >= 0 && it.right <= layout.width && it.bottom <= layout.height) }
    }

    private fun GraphLayout.box(n: Int) = boxes.getValue(key(n))
    private fun GraphLayout.edge(e: GraphEdge) = edges.single { it.edge == e }

    @Test
    fun `sub-issues hang under their parent, a parent's childless sub-issues stacked in a column`() {
        // 1 has 2 (with its own 5 and 6) and the childless 3, 4 and 7.
        val edges = listOf(parent(1, 2), parent(1, 3), parent(1, 4), parent(1, 7), parent(2, 5), parent(2, 6))
        val layout = IssueGraphLayout.layout(listOf(1, 2, 3, 4, 5, 6, 7).map { key(it) }, edges)
        assertNoOverlap(layout)
        assertTrue(layout.box(1).bottom < layout.box(2).y)
        assertTrue(layout.box(2).bottom < layout.box(5).y)
        // 3, 4 and 7: one column, in GitHub's order.
        assertEquals(setOf(layout.box(3).x), setOf(layout.box(4).x, layout.box(7).x))
        assertTrue(layout.box(3).y < layout.box(4).y && layout.box(4).y < layout.box(7).y)
        // 5 and 6 are only two: side by side under 2, which sits between them.
        assertEquals(layout.box(5).y, layout.box(6).y)
        assertTrue(layout.box(2).centerX in layout.box(5).centerX..layout.box(6).centerX)
        // Connectors: down from the parent, into the top of a subtree or the left of a stacked card.
        val toSubtree = layout.edge(parent(1, 2))
        assertEquals(Route.TREE, toSubtree.route)
        assertEquals(LPoint(layout.box(1).centerX, layout.box(1).bottom), toSubtree.points.first())
        assertEquals(LPoint(layout.box(2).centerX, layout.box(2).y), toSubtree.points.last())
        assertEquals(LPoint(layout.box(4).x, layout.box(4).centerY), layout.edge(parent(1, 4)).points.last())
        // Only straight runs.
        layout.edges.forEach { e -> e.points.zipWithNext { a, b -> assertTrue(a.x == b.x || a.y == b.y) } }
    }

    @Test
    fun `an issue without a parent hangs under its blocker, other blocking relations are curves`() {
        val edges = listOf(blocks(1, 2), parent(2, 3), parent(10, 11), blocks(11, 3), blocks(3, 1))
        val layout = IssueGraphLayout.layout(listOf(1, 2, 3, 10, 11).map { key(it) }, edges)
        assertNoOverlap(layout)
        assertTrue(layout.box(1).bottom < layout.box(2).y)
        assertEquals(Route.TREE, layout.edge(blocks(1, 2)).route)
        // 3 has a parent, and 3 → 1 would close a cycle: both stay curves.
        val curve = layout.edge(blocks(11, 3))
        assertEquals(Route.CURVE, curve.route)
        assertEquals(4, curve.points.size)
        assertEquals(Route.CURVE, layout.edge(blocks(3, 1)).route)
        val start = curve.points.first()
        val box = layout.box(11)
        assertTrue(start.x in box.x..box.right && start.y in box.y..box.bottom)
    }

    @Test
    fun `hierarchies are separate blocks, the biggest first, and big ones stay in bounds`() {
        val chain = (1 until 12).map { parent(it, it + 1) }
        val family = (101..140).map { parent(100, it) }
        val nodes = ((1..12) + (100..140) + listOf(200, 201)).map { key(it) }
        val layout = IssueGraphLayout.layout(nodes, chain + family + blocks(5, 120))
        assertEquals(nodes.size, layout.boxes.size)
        assertNoOverlap(layout)
        assertTrue("the family of 41 comes first", layout.box(100).x <= layout.box(1).x || layout.box(100).y < layout.box(1).y)
        // 40 childless sub-issues: columns of 8, not one row of 40.
        val columns = (101..140).map { layout.box(it).x }.toSet()
        assertEquals(5, columns.size)
        assertEquals(GraphLayout.EMPTY, IssueGraphLayout.layout(emptyList(), emptyList()))
        assertEquals(key(200), layout.nodeAt(layout.box(200).x + 1, layout.box(200).y + 1))
    }

    @Test
    fun `a blocking relation inside a column goes around the cards between`() {
        val edges = listOf(parent(1, 2), parent(1, 3), parent(1, 4), blocks(2, 4))
        val layout = IssueGraphLayout.layout(listOf(1, 2, 3, 4).map { key(it) }, edges)
        val curve = layout.edge(blocks(2, 4))
        assertEquals(layout.box(2).right, curve.points.first().x)
        assertEquals(layout.box(4).right, curve.points.last().x)
        assertTrue(curve.points[1].x > layout.box(2).right && curve.points[2].x > layout.box(4).right)
    }
}
