package io.github.natank25.issues.graph

import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A point or box in layout units (unscaled pixels). */
data class LPoint(val x: Int, val y: Int)

data class LBox(val x: Int, val y: Int, val width: Int, val height: Int) {
    val centerX: Int get() = x + width / 2
    val bottom: Int get() = y + height
    fun contains(px: Int, py: Int) = px in x until x + width && py in y until y + height
}

/** An edge to draw: from the source through [points] to the target, ending in an arrow. */
data class RoutedEdge(val edge: GraphEdge, val points: List<LPoint>)

data class GraphLayout(val boxes: Map<IssueKey, LBox>, val edges: List<RoutedEdge>, val width: Int, val height: Int) {
    fun nodeAt(x: Int, y: Int): IssueKey? = boxes.entries.firstOrNull { it.value.contains(x, y) }?.key

    companion object {
        val EMPTY = GraphLayout(emptyMap(), emptyList(), 0, 0)
    }
}

/**
 * Lays out issues in layers, parents and blocking issues above what they lead to (a Sugiyama-style layout):
 * cycles broken, longest-path layers, edges spanning layers routed through placeholders, crossings reduced by
 * barycenters, then each connected group packed in rows. No Swing.
 */
object IssueGraphLayout {
    const val NODE_WIDTH = 230
    const val NODE_HEIGHT = 50
    private const val H_GAP = 28
    private const val V_GAP = 64
    private const val DUMMY_WIDTH = 16
    private const val GROUP_GAP = 60
    private const val MARGIN = 24
    private const val SWEEPS = 6

    fun layout(nodes: Collection<IssueKey>, edges: List<GraphEdge>): GraphLayout {
        if (nodes.isEmpty()) return GraphLayout.EMPTY
        val nodeSet = nodes.toSet()
        val usable = edges.filter { it.from in nodeSet && it.to in nodeSet && it.from != it.to }
        val groups = components(nodes.sortedWith(IssueGraph.NEWEST_FIRST), usable)
            .map { group -> layoutGroup(group, usable.filter { it.from in group }) }
            .sortedByDescending { it.boxes.size }
        return pack(groups)
    }

    /** Connected groups, each in the given order of its first member. */
    private fun components(nodes: List<IssueKey>, edges: List<GraphEdge>): List<Set<IssueKey>> {
        val neighbours = HashMap<IssueKey, MutableList<IssueKey>>()
        edges.forEach {
            neighbours.getOrPut(it.from) { mutableListOf() } += it.to
            neighbours.getOrPut(it.to) { mutableListOf() } += it.from
        }
        val seen = HashSet<IssueKey>()
        val groups = mutableListOf<Set<IssueKey>>()
        for (start in nodes) {
            if (!seen.add(start)) continue
            val group = linkedSetOf(start)
            val queue = ArrayDeque(listOf(start))
            while (queue.isNotEmpty()) neighbours[queue.removeFirst()].orEmpty().forEach { if (seen.add(it)) { group += it; queue += it } }
            groups += group
        }
        return groups
    }

    /** A layer element: an issue, or a placeholder an edge passes through. */
    private sealed interface Item {
        data class Node(val key: IssueKey) : Item
        class Dummy : Item
    }

    private fun layoutGroup(group: Set<IssueKey>, edges: List<GraphEdge>): GraphLayout {
        val order = group.toList()
        val index = order.withIndex().associate { it.value to it.index }
        // Break cycles: edges that go back in a depth-first search are laid out reversed.
        val out = edges.groupBy { it.from }
        val state = HashMap<IssueKey, Int>() // 1 visiting, 2 done
        val reversed = HashSet<GraphEdge>()
        fun dfs(start: IssueKey) {
            val stack = ArrayDeque<Pair<IssueKey, Iterator<GraphEdge>>>()
            state[start] = 1
            stack.addLast(start to out[start].orEmpty().sortedBy { index[it.to] }.iterator())
            while (stack.isNotEmpty()) {
                val (node, iterator) = stack.last()
                if (!iterator.hasNext()) {
                    state[node] = 2
                    stack.removeLast()
                    continue
                }
                val edge = iterator.next()
                when (state[edge.to]) {
                    1 -> reversed += edge
                    2 -> Unit
                    else -> {
                        state[edge.to] = 1
                        stack.addLast(edge.to to out[edge.to].orEmpty().sortedBy { index[it.to] }.iterator())
                    }
                }
            }
        }
        val hasIncoming = edges.map { it.to }.toSet()
        order.filter { it !in hasIncoming }.forEach { if (it !in state) dfs(it) }
        order.forEach { if (it !in state) dfs(it) }
        val directed = edges.map { if (it in reversed) Triple(it.to, it.from, it) else Triple(it.from, it.to, it) }

        // Longest-path layers, in topological order.
        val layer = HashMap<IssueKey, Int>()
        val incoming = directed.groupBy { it.second }
        val outgoing = directed.groupBy { it.first }
        val pending = order.associateWith { incoming[it].orEmpty().size }.toMutableMap()
        val ready = ArrayDeque(order.filter { pending[it] == 0 })
        while (ready.isNotEmpty()) {
            val node = ready.removeFirst()
            layer[node] = incoming[node].orEmpty().maxOfOrNull { layer.getValue(it.first) + 1 } ?: 0
            outgoing[node].orEmpty().forEach { (_, to, _) ->
                pending[to] = pending.getValue(to) - 1
                if (pending[to] == 0) ready += to
            }
        }
        // Pull sources down next to what they lead to, so a lone blocker doesn't sit far above.
        for (node in order.reversed()) {
            if (incoming[node].isNullOrEmpty() && !outgoing[node].isNullOrEmpty()) {
                layer[node] = outgoing.getValue(node).minOf { layer.getValue(it.second) } - 1
            }
        }

        // Layers with placeholders for long edges.
        val layers = mutableListOf<MutableList<Item>>()
        fun add(item: Item, at: Int) {
            while (layers.size <= at) layers += mutableListOf<Item>()
            layers[at] += item
        }
        val nodeItems = order.associateWith { Item.Node(it) }
        order.forEach { add(nodeItems.getValue(it), layer.getValue(it)) }
        val chains = HashMap<GraphEdge, List<Item>>()
        val up = HashMap<Item, MutableList<Item>>()
        val down = HashMap<Item, MutableList<Item>>()
        for ((from, to, edge) in directed) {
            val chain = mutableListOf<Item>(nodeItems.getValue(from))
            for (l in layer.getValue(from) + 1 until layer.getValue(to)) {
                val dummy = Item.Dummy()
                add(dummy, l)
                chain += dummy
            }
            chain += nodeItems.getValue(to)
            chain.zipWithNext { a, b ->
                down.getOrPut(a) { mutableListOf() } += b
                up.getOrPut(b) { mutableListOf() } += a
            }
            chains[edge] = chain
        }

        // Fewer crossings: order each layer by its neighbours' average position, down then up.
        val position = HashMap<Item, Double>()
        fun number(l: List<Item>) = l.forEachIndexed { i, item -> position[item] = i.toDouble() }
        layers.forEach(::number)
        repeat(SWEEPS) { sweep ->
            val downward = sweep % 2 == 0
            val range = if (downward) 1 until layers.size else (layers.size - 2) downTo 0
            for (l in range) {
                val neighbours = if (downward) up else down
                val keyed = layers[l].map { item ->
                    val n = neighbours[item].orEmpty()
                    item to (if (n.isEmpty()) position.getValue(item) else n.sumOf { position.getValue(it) } / n.size)
                }
                layers[l] = keyed.sortedBy { it.second }.map { it.first }.toMutableList()
                number(layers[l])
            }
        }

        // Coordinates: each item near its upper neighbours, keeping the order and the gaps.
        fun width(item: Item) = if (item is Item.Node) NODE_WIDTH else DUMMY_WIDTH
        val x = HashMap<Item, Double>()
        for ((l, items) in layers.withIndex()) {
            var right = Double.NEGATIVE_INFINITY
            for (item in items) {
                val n = up[item].orEmpty()
                val desired = if (l == 0 || n.isEmpty()) right + H_GAP else n.sumOf { x.getValue(it) + width(it) / 2.0 } / n.size - width(item) / 2.0
                val placed = if (right == Double.NEGATIVE_INFINITY) max(desired, 0.0).takeIf { desired.isFinite() } ?: 0.0 else max(desired, right + H_GAP)
                x[item] = placed
                right = placed + width(item)
            }
        }
        // Parents above their children: centre an item over what it leads to when there is room.
        for (l in layers.indices.reversed()) {
            val items = layers[l]
            for ((i, item) in items.withIndex()) {
                val n = down[item].orEmpty()
                if (n.isEmpty()) continue
                val desired = n.sumOf { x.getValue(it) + width(it) / 2.0 } / n.size - width(item) / 2.0
                val min = if (i == 0) Double.NEGATIVE_INFINITY else x.getValue(items[i - 1]) + width(items[i - 1]) + H_GAP
                val maxX = if (i == items.lastIndex) Double.POSITIVE_INFINITY else x.getValue(items[i + 1]) - width(item) - H_GAP
                if (min <= maxX) x[item] = desired.coerceIn(min, maxX)
            }
        }
        val shift = -(x.values.minOrNull() ?: 0.0)
        val boxes = HashMap<IssueKey, LBox>()
        val centers = HashMap<Item, Pair<Int, Int>>() // centre x, top y
        for ((l, items) in layers.withIndex()) {
            val top = l * (NODE_HEIGHT + V_GAP)
            for (item in items) {
                val left = (x.getValue(item) + shift).roundToInt()
                centers[item] = (left + width(item) / 2) to top
                if (item is Item.Node) boxes[item.key] = LBox(left, top, NODE_WIDTH, NODE_HEIGHT)
            }
        }
        val routed = edges.map { edge ->
            val chain = chains.getValue(edge)
            val points = chain.mapIndexed { i, item ->
                val (cx, top) = centers.getValue(item)
                when {
                    i == 0 -> LPoint(cx, top + NODE_HEIGHT)
                    i == chain.lastIndex -> LPoint(cx, top)
                    else -> LPoint(cx, top + NODE_HEIGHT / 2)
                }
            }
            RoutedEdge(edge, if (edge in reversed) points.reversed() else points)
        }
        val spread = spreadAnchors(routed, boxes)
        val width = boxes.values.maxOf { it.x + it.width }.coerceAtLeast(centers.values.maxOf { it.first })
        return GraphLayout(boxes, spread, width, layers.size * (NODE_HEIGHT + V_GAP) - V_GAP)
    }

    /**
     * Several arrows leaving or entering the same side of an issue get their own points along it, in the order of
     * where they come from, so they don't meet in one point.
     */
    private fun spreadAnchors(edges: List<RoutedEdge>, boxes: Map<IssueKey, LBox>): List<RoutedEdge> {
        // (edge index, is its start) by (issue, side's y)
        val ends = HashMap<Pair<IssueKey, Int>, MutableList<Pair<Int, Boolean>>>()
        edges.forEachIndexed { i, routed ->
            ends.getOrPut(routed.edge.from to routed.points.first().y) { mutableListOf() } += i to true
            ends.getOrPut(routed.edge.to to routed.points.last().y) { mutableListOf() } += i to false
        }
        val points = edges.map { it.points.toMutableList() }
        for ((place, list) in ends) {
            if (list.size < 2) continue
            val box = boxes.getValue(place.first)
            // Order by the point the arrow goes to next, then keep sub-issue arrows left of blocking ones.
            val sorted = list.sortedWith(compareBy({ (i, start) -> points[i][if (start) 1 else points[i].size - 2].x }, { (i, _) -> edges[i].edge.kind }))
            sorted.forEachIndexed { n, (i, start) ->
                val x = box.x + (box.width * (0.15 + 0.7 * (n + 1) / (sorted.size + 1))).roundToInt()
                val at = if (start) 0 else points[i].lastIndex
                points[i][at] = points[i][at].copy(x = x)
            }
        }
        return edges.mapIndexed { i, routed -> routed.copy(points = points[i]) }
    }

    /** Groups in rows about as wide as the whole is tall, biggest first. */
    private fun pack(groups: List<GraphLayout>): GraphLayout {
        val area = groups.sumOf { (it.width + GROUP_GAP).toLong() * (it.height + GROUP_GAP) }
        val rowWidth = max(groups.maxOf { it.width }, (sqrt(area.toDouble()) * 1.6).roundToInt())
        val boxes = HashMap<IssueKey, LBox>()
        val edges = mutableListOf<RoutedEdge>()
        var x = 0
        var y = 0
        var rowHeight = 0
        var width = 0
        for (group in groups) {
            if (x > 0 && x + group.width > rowWidth) {
                x = 0
                y += rowHeight + GROUP_GAP
                rowHeight = 0
            }
            val dx = MARGIN + x
            val dy = MARGIN + y
            group.boxes.forEach { (key, box) -> boxes[key] = box.copy(x = box.x + dx, y = box.y + dy) }
            group.edges.forEach { edge -> edges += edge.copy(points = edge.points.map { LPoint(it.x + dx, it.y + dy) }) }
            x += group.width + GROUP_GAP
            width = max(width, x - GROUP_GAP)
            rowHeight = max(rowHeight, group.height)
        }
        return GraphLayout(boxes, edges, width + 2 * MARGIN, y + rowHeight + 2 * MARGIN)
    }
}
