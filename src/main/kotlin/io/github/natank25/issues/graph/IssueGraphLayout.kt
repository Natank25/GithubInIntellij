package io.github.natank25.issues.graph

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A point or box in layout units (unscaled pixels). */
data class LPoint(val x: Int, val y: Int)

data class LBox(val x: Int, val y: Int, val width: Int, val height: Int) {
    val centerX: Int get() = x + width / 2
    val centerY: Int get() = y + height / 2
    val right: Int get() = x + width
    val bottom: Int get() = y + height
    fun contains(px: Int, py: Int) = px in x until x + width && py in y until y + height
}

/** How an edge is drawn. */
enum class Route {
    /** A connector of the tree: straight segments through [RoutedEdge.points], with rounded corners. */
    TREE,

    /** A cubic curve: start, two control points, end. */
    CURVE,
}

/** An edge to draw from the source to the target, ending in an arrow. */
data class RoutedEdge(val edge: GraphEdge, val points: List<LPoint>, val route: Route = Route.TREE)

data class GraphLayout(val boxes: Map<IssueKey, LBox>, val edges: List<RoutedEdge>, val width: Int, val height: Int) {
    fun nodeAt(x: Int, y: Int): IssueKey? = boxes.entries.firstOrNull { it.value.contains(x, y) }?.key

    companion object {
        val EMPTY = GraphLayout(emptyMap(), emptyList(), 0, 0)
    }
}

/**
 * Lays out issues like an organisation chart. Sub-issues hang under their parent; an issue without a parent hangs
 * under an issue blocking it, so blocking chains read downwards. Several sub-issues without sub-issues of their own
 * are stacked in a column under their parent instead of spreading sideways. Each hierarchy is a block of its own;
 * blocks are packed in rows, the biggest first. The other blocking relations are drawn as curves over the chart
 * and don't move anything. No Swing.
 */
object IssueGraphLayout {
    const val NODE_WIDTH = 230
    const val NODE_HEIGHT = 50
    private const val H_GAP = 24
    private const val V_GAP = 48
    private const val STACK_GAP = 10
    /** How far stacked cards sit to the right of their connector. */
    private const val INDENT = 30
    private const val SPINE = 14
    /** From this many sub-issues without sub-issues, they are stacked. */
    private const val STACK_MIN = 3
    private const val STACK_ROWS = 8
    private const val BLOCK_GAP = 56
    private const val MARGIN = 24

    fun layout(nodes: Collection<IssueKey>, edges: List<GraphEdge>): GraphLayout {
        if (nodes.isEmpty()) return GraphLayout.EMPTY
        val ordered = nodes.distinct().sortedWith(IssueGraph.NEWEST_FIRST)
        val nodeSet = ordered.toSet()
        val usable = edges.filter { it.from in nodeSet && it.to in nodeSet && it.from != it.to }.distinct()

        // The tree: sub-issue relations first, then blocking ones for issues still without a parent; never a cycle.
        val treeParent = HashMap<IssueKey, GraphEdge>()
        fun createsCycle(parent: IssueKey, child: IssueKey): Boolean {
            var current: IssueKey? = parent
            val seen = HashSet<IssueKey>()
            while (current != null && seen.add(current)) {
                if (current == child) return true
                current = treeParent[current]?.from
            }
            return false
        }
        for (kind in listOf(EdgeKind.PARENT, EdgeKind.BLOCKS)) {
            for (edge in usable) {
                if (edge.kind == kind && edge.to !in treeParent && !createsCycle(edge.from, edge.to)) treeParent[edge.to] = edge
            }
        }
        val children = LinkedHashMap<IssueKey, MutableList<GraphEdge>>()
        // Sub-issues in GitHub's order, then issues hanging under a blocker.
        for (kind in listOf(EdgeKind.PARENT, EdgeKind.BLOCKS)) {
            usable.filter { it.kind == kind && treeParent[it.to] == it }.forEach { children.getOrPut(it.from) { mutableListOf() } += it }
        }

        val blocks = ordered.filter { it !in treeParent }
            .map { block(it, children) }
            .sortedByDescending { it.boxes.size }
        val packed = pack(blocks)
        val treeEdges = treeParent.values.toSet()
        val curves = curves(usable.filter { it !in treeEdges }, packed.boxes)
        return packed.copy(edges = packed.edges + curves)
    }

    /** A laid-out subtree, at (0, 0). [anchor] is where a connector from above enters it. */
    private class Block(val width: Int, val height: Int, val anchor: Int, val boxes: Map<IssueKey, LBox>, val edges: List<RoutedEdge>) {
        fun moved(dx: Int, dy: Int) = Block(
            width, height, anchor + dx,
            boxes.mapValues { (_, b) -> b.copy(x = b.x + dx, y = b.y + dy) },
            edges.map { e -> e.copy(points = e.points.map { LPoint(it.x + dx, it.y + dy) }) },
        )
    }

    /** What sits in a node's children row: a child's subtree, or a column of stacked childless children. */
    private sealed interface Part {
        class Subtree(val edge: GraphEdge, val block: Block) : Part
        class Column(val edges: List<GraphEdge>) : Part
    }

    private fun block(node: IssueKey, children: Map<IssueKey, List<GraphEdge>>, path: Set<IssueKey> = emptySet()): Block {
        val kids = children[node].orEmpty().filter { it.to !in path }
        if (kids.isEmpty()) return Block(NODE_WIDTH, NODE_HEIGHT, NODE_WIDTH / 2, mapOf(node to LBox(0, 0, NODE_WIDTH, NODE_HEIGHT)), emptyList())
        val leaves = kids.filter { children[it.to].isNullOrEmpty() }
        val stack = leaves.size >= STACK_MIN
        val parts = buildList<Part> {
            kids.filter { !stack || it !in leaves }.forEach { add(Part.Subtree(it, block(it.to, children, path + node))) }
            if (stack) leaves.chunked(STACK_ROWS).forEach { add(Part.Column(it)) }
        }
        fun width(part: Part) = when (part) {
            is Part.Subtree -> part.block.width
            is Part.Column -> INDENT + NODE_WIDTH
        }
        val rowTop = NODE_HEIGHT + V_GAP
        val busY = NODE_HEIGHT + V_GAP / 2
        val offsets = parts.runningFold(0) { x, part -> x + width(part) + H_GAP }.dropLast(1)
        val anchors = parts.mapIndexed { i, part ->
            offsets[i] + when (part) {
                is Part.Subtree -> part.block.anchor
                is Part.Column -> SPINE
            }
        }
        // The parent above the middle of its children; alone over one column, it sits at the column's left.
        val singleColumn = parts.size == 1 && parts[0] is Part.Column
        var parentX = if (singleColumn) 0 else (anchors.first() + anchors.last()) / 2 - NODE_WIDTH / 2
        var rowX = 0
        if (parentX < 0) {
            rowX = -parentX
            parentX = 0
        }
        val parentAnchor = if (singleColumn) SPINE else parentX + NODE_WIDTH / 2
        val boxes = HashMap<IssueKey, LBox>()
        boxes[node] = LBox(parentX, 0, NODE_WIDTH, NODE_HEIGHT)
        val edges = mutableListOf<RoutedEdge>()
        var height = NODE_HEIGHT
        for ((i, part) in parts.withIndex()) {
            val x = rowX + offsets[i]
            when (part) {
                is Part.Subtree -> {
                    val child = part.block.moved(x, rowTop)
                    boxes += child.boxes
                    edges += child.edges
                    edges += RoutedEdge(part.edge, clean(listOf(
                        LPoint(parentAnchor, NODE_HEIGHT), LPoint(parentAnchor, busY), LPoint(child.anchor, busY), LPoint(child.anchor, rowTop),
                    )))
                    height = max(height, rowTop + child.height)
                }
                is Part.Column -> {
                    val spine = x + SPINE
                    part.edges.forEachIndexed { row, edge ->
                        val y = rowTop + row * (NODE_HEIGHT + STACK_GAP)
                        val box = LBox(x + INDENT, y, NODE_WIDTH, NODE_HEIGHT)
                        boxes[edge.to] = box
                        edges += RoutedEdge(edge, clean(listOf(
                            LPoint(parentAnchor, NODE_HEIGHT), LPoint(parentAnchor, busY), LPoint(spine, busY),
                            LPoint(spine, box.centerY), LPoint(box.x, box.centerY),
                        )))
                        height = max(height, box.bottom)
                    }
                }
            }
        }
        val width = max(parentX + NODE_WIDTH, rowX + offsets.last() + width(parts.last()))
        return Block(width, height, parentX + NODE_WIDTH / 2, boxes, edges)
    }

    /** Without repeated points and without points in the middle of a straight run. */
    private fun clean(points: List<LPoint>): List<LPoint> {
        val unique = points.fold(mutableListOf<LPoint>()) { list, p -> list.apply { if (lastOrNull() != p) add(p) } }
        if (unique.size < 3) return unique
        val result = mutableListOf(unique.first())
        for (i in 1 until unique.lastIndex) {
            val a = result.last()
            val b = unique[i]
            val c = unique[i + 1]
            val straight = (a.x == b.x && b.x == c.x) || (a.y == b.y && b.y == c.y)
            if (!straight) result += b
        }
        result += unique.last()
        return result
    }

    /** Blocks in rows about as wide as the whole is tall. */
    private fun pack(blocks: List<Block>): GraphLayout {
        val area = blocks.sumOf { (it.width + BLOCK_GAP).toLong() * (it.height + BLOCK_GAP) }
        val rowWidth = max(blocks.maxOf { it.width }, (sqrt(area.toDouble()) * 1.8).roundToInt())
        val boxes = HashMap<IssueKey, LBox>()
        val edges = mutableListOf<RoutedEdge>()
        var x = 0
        var y = 0
        var rowHeight = 0
        var width = 0
        for (block in blocks) {
            if (x > 0 && x + block.width > rowWidth) {
                x = 0
                y += rowHeight + BLOCK_GAP
                rowHeight = 0
            }
            val placed = block.moved(MARGIN + x, MARGIN + y)
            boxes += placed.boxes
            edges += placed.edges
            x += block.width + BLOCK_GAP
            width = max(width, x - BLOCK_GAP)
            rowHeight = max(rowHeight, block.height)
        }
        return GraphLayout(boxes, edges, width + 2 * MARGIN, y + rowHeight + 2 * MARGIN)
    }

    private enum class Side { TOP, BOTTOM, LEFT, RIGHT }

    /**
     * Relations the tree doesn't show, as curves between the facing sides of the two cards; several curves on one
     * side of a card get their own points along it.
     */
    private fun curves(edges: List<GraphEdge>, boxes: Map<IssueKey, LBox>): List<RoutedEdge> {
        class End(val edge: Int, val start: Boolean, val side: Side)
        val ends = HashMap<Pair<IssueKey, Side>, MutableList<End>>()
        val sides = edges.mapIndexed { i, edge ->
            val s = boxes.getValue(edge.from)
            val t = boxes.getValue(edge.to)
            val sameColumn = s.x < t.right && t.x < s.right
            val apart = t.y - s.bottom > V_GAP || s.y - t.bottom > V_GAP
            val (from, to) = when {
                // Cards in one column with others between them: out to the right and back, around those cards.
                sameColumn && apart -> Side.RIGHT to Side.RIGHT
                t.y >= s.bottom -> Side.BOTTOM to Side.TOP
                t.bottom <= s.y -> Side.TOP to Side.BOTTOM
                t.x >= s.right -> Side.RIGHT to Side.LEFT
                else -> Side.LEFT to Side.RIGHT
            }
            ends.getOrPut(edge.from to from) { mutableListOf() } += End(i, true, from)
            ends.getOrPut(edge.to to to) { mutableListOf() } += End(i, false, to)
            from to to
        }
        val points = arrayOfNulls<LPoint>(edges.size * 2)
        for ((place, list) in ends) {
            val box = boxes.getValue(place.first)
            val side = place.second
            val horizontal = side == Side.TOP || side == Side.BOTTOM
            // Ordered by where the other card is, so the curves don't cross at the card.
            val sorted = list.sortedBy { end ->
                val other = boxes.getValue(if (end.start) edges[end.edge].to else edges[end.edge].from)
                if (horizontal) other.centerX else other.centerY
            }
            sorted.forEachIndexed { n, end ->
                val f = 0.2 + 0.6 * (n + 1) / (sorted.size + 1)
                points[end.edge * 2 + if (end.start) 0 else 1] = when (side) {
                    Side.TOP -> LPoint(box.x + (box.width * f).roundToInt(), box.y)
                    Side.BOTTOM -> LPoint(box.x + (box.width * f).roundToInt(), box.bottom)
                    Side.LEFT -> LPoint(box.x, box.y + (box.height * f).roundToInt())
                    Side.RIGHT -> LPoint(box.right, box.y + (box.height * f).roundToInt())
                }
            }
        }
        return edges.mapIndexed { i, edge ->
            val start = points[i * 2]!!
            val end = points[i * 2 + 1]!!
            val (fromSide, toSide) = sides[i]
            val span = max(kotlin.math.abs(end.x - start.x), kotlin.math.abs(end.y - start.y))
            val pull = if (fromSide == toSide) 30 + span / 6 else max(40, (span * 0.35).roundToInt())
            RoutedEdge(edge, listOf(start, control(start, fromSide, pull), control(end, toSide, pull), end), Route.CURVE)
        }
    }

    private fun control(point: LPoint, side: Side, pull: Int) = when (side) {
        Side.TOP -> LPoint(point.x, point.y - pull)
        Side.BOTTOM -> LPoint(point.x, point.y + pull)
        Side.LEFT -> LPoint(point.x - pull, point.y)
        Side.RIGHT -> LPoint(point.x + pull, point.y)
    }
}
