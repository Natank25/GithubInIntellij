package io.github.natank25.actions.graphs

/** A node's card, in unscaled pixels; an expanded group lists its [legs] under its header, [LEG_HEIGHT] each. */
data class NodeBox(val key: String, val x: Int, val y: Int, val width: Int, val height: Int, val legs: List<Long>) {
    fun contains(px: Int, py: Int) = px in x until x + width && py in y until y + height

    /** The leg (API job id) at height [py], when the card lists its legs. */
    fun legAt(py: Int): Long? {
        val index = (py - y - JobGraphLayout.NODE_HEIGHT) / JobGraphLayout.LEG_HEIGHT
        return if (py - y < JobGraphLayout.NODE_HEIGHT) null else legs.getOrNull(index)
    }
}

/**
 * Where the [JobGraph]'s cards go: one column per layer, left to right, each column centred on the tallest; an
 * edge from each needed card to the card needing it. No Swing.
 */
data class JobGraphLayout(val boxes: Map<String, NodeBox>, val edges: List<Pair<String, String>>, val width: Int, val height: Int) {
    fun nodeAt(x: Int, y: Int): NodeBox? = boxes.values.firstOrNull { it.contains(x, y) }

    companion object {
        const val NODE_WIDTH = 200
        const val NODE_HEIGHT = 46
        const val LEG_HEIGHT = 20
        const val COLUMN_GAP = 56
        const val ROW_GAP = 14
        const val MARGIN = 16

        val EMPTY = JobGraphLayout(emptyMap(), emptyList(), 0, 0)

        /** Lays out [graph] with the groups in [expanded] listing their legs. */
        fun of(graph: JobGraph, expanded: Set<String>): JobGraphLayout {
            fun heightOf(node: GraphNode) = NODE_HEIGHT + if (node.group && node.key in expanded) node.jobs.size * LEG_HEIGHT + 4 else 0
            val columnHeights = graph.layers.map { layer -> layer.sumOf { heightOf(graph.nodes.getValue(it)) } + ROW_GAP * (layer.size - 1).coerceAtLeast(0) }
            val tallest = columnHeights.maxOrNull() ?: 0
            val boxes = LinkedHashMap<String, NodeBox>()
            graph.layers.forEachIndexed { column, layer ->
                val x = MARGIN + column * (NODE_WIDTH + COLUMN_GAP)
                var y = MARGIN + (tallest - columnHeights[column]) / 2
                for (key in layer) {
                    val node = graph.nodes.getValue(key)
                    val height = heightOf(node)
                    val legs = if (node.group && key in expanded) node.jobs.map { it.id } else emptyList()
                    boxes[key] = NodeBox(key, x, y, NODE_WIDTH, height, legs)
                    y += height + ROW_GAP
                }
            }
            val edges = graph.nodes.values.flatMap { node -> node.needs.filter { it in boxes }.map { it to node.key } }
            val columns = graph.layers.count { it.isNotEmpty() }
            val width = if (columns == 0) 0 else 2 * MARGIN + columns * NODE_WIDTH + (columns - 1) * COLUMN_GAP
            return JobGraphLayout(boxes, edges, width, if (boxes.isEmpty()) 0 else tallest + 2 * MARGIN)
        }
    }
}
