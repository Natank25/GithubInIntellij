package io.github.natank25.issues.graph

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueWithRelations
import io.github.natank25.api.model.RelatedIssue

/** An issue in any repository. */
data class IssueKey(val repo: RepoCoordinates, val number: Int)

val RelatedIssue.key: IssueKey get() = IssueKey(repo, number)

/** An issue of the graph. [progress] is (completed, total) sub-issues, known only for issues that were read. */
data class GraphNode(val issue: RelatedIssue, val progress: Pair<Int, Int>?) {
    val key: IssueKey get() = issue.key
    val open: Boolean get() = issue.state == IssueState.OPEN
}

enum class EdgeKind {
    /** From a parent to its sub-issue. */
    PARENT,

    /** From the blocking issue to the issue it blocks. */
    BLOCKS,
}

data class GraphEdge(val from: IssueKey, val to: IssueKey, val kind: EdgeKind)

/**
 * Issues and their relations: parent to sub-issue and blocking to blocked. Built from the issues that were read;
 * issues they mention but that weren't read (closed ones when only open issues were read, other repositories')
 * are nodes too. No Swing.
 */
class IssueGraph private constructor(
    val nodes: Map<IssueKey, GraphNode>,
    val edges: List<GraphEdge>,
) {
    private val childrenOf: Map<IssueKey, List<IssueKey>> =
        edges.filter { it.kind == EdgeKind.PARENT }.groupBy({ it.from }, { it.to })
    private val parentOf: Map<IssueKey, IssueKey> =
        edges.filter { it.kind == EdgeKind.PARENT }.associate { it.to to it.from }
    private val blockersOf: Map<IssueKey, List<IssueKey>> =
        edges.filter { it.kind == EdgeKind.BLOCKS }.groupBy({ it.to }, { it.from })
    private val blockedOf: Map<IssueKey, List<IssueKey>> =
        edges.filter { it.kind == EdgeKind.BLOCKS }.groupBy({ it.from }, { it.to })

    /** Sub-issues in GitHub's order. */
    fun children(key: IssueKey): List<IssueKey> = childrenOf[key].orEmpty()

    fun parent(key: IssueKey): IssueKey? = parentOf[key]

    fun blockers(key: IssueKey): List<IssueKey> = blockersOf[key].orEmpty()

    fun blocked(key: IssueKey): List<IssueKey> = blockedOf[key].orEmpty()

    /** Open issues blocking [key]. */
    fun openBlockers(key: IssueKey): List<IssueKey> = blockers(key).filter { nodes[it]?.open == true }

    /** Issues at the top of a hierarchy: with sub-issues and no parent; newest first. */
    fun hierarchyRoots(): List<IssueKey> =
        childrenOf.keys.filter { it !in parentOf }.sortedWith(NEWEST_FIRST)

    /** [key] and its ancestors, the top one first. */
    fun pathFromRoot(key: IssueKey): List<IssueKey> {
        val path = ArrayDeque<IssueKey>()
        var current: IssueKey? = key
        while (current != null && current !in path) {
            path.addFirst(current)
            current = parentOf[current]
        }
        return path.toList()
    }

    /** Issues with at least one relation. */
    fun related(): Set<IssueKey> = edges.flatMapTo(HashSet()) { listOf(it.from, it.to) }

    /** The issues [key] is connected to through relations of [kinds], itself included. */
    fun connected(key: IssueKey, kinds: Set<EdgeKind> = EdgeKind.entries.toSet()): Set<IssueKey> {
        val neighbours = HashMap<IssueKey, MutableList<IssueKey>>()
        for (edge in edges) {
            if (edge.kind !in kinds) continue
            neighbours.getOrPut(edge.from) { mutableListOf() } += edge.to
            neighbours.getOrPut(edge.to) { mutableListOf() } += edge.from
        }
        val seen = linkedSetOf(key)
        val queue = ArrayDeque(listOf(key))
        while (queue.isNotEmpty()) {
            neighbours[queue.removeFirst()].orEmpty().forEach { if (seen.add(it)) queue += it }
        }
        return seen
    }

    companion object {
        val NEWEST_FIRST: Comparator<IssueKey> =
            compareBy<IssueKey>({ it.repo.fullName.lowercase() }).thenByDescending { it.number }

        fun build(issues: List<IssueWithRelations>): IssueGraph {
            val nodes = LinkedHashMap<IssueKey, GraphNode>()
            fun mention(issue: RelatedIssue) {
                nodes.putIfAbsent(issue.key, GraphNode(issue, null))
            }
            // Read issues first, so their progress wins over a mention.
            for (read in issues) {
                val progress = if (read.subIssuesTotal > 0) read.subIssuesCompleted to read.subIssuesTotal else null
                nodes[read.issue.key] = GraphNode(read.issue, progress)
            }
            val edges = LinkedHashSet<GraphEdge>()
            for (read in issues) {
                val key = read.issue.key
                read.parent?.let {
                    mention(it)
                    edges += GraphEdge(it.key, key, EdgeKind.PARENT)
                }
                read.subIssues.forEach {
                    mention(it)
                    edges += GraphEdge(key, it.key, EdgeKind.PARENT)
                }
                read.blockedBy.forEach {
                    mention(it)
                    edges += GraphEdge(it.key, key, EdgeKind.BLOCKS)
                }
                read.blocking.forEach {
                    mention(it)
                    edges += GraphEdge(key, it.key, EdgeKind.BLOCKS)
                }
            }
            // A parent's own list gives the sub-issues' order; edges found only from the child's side go last.
            val parentEdges = edges.filter { it.kind == EdgeKind.PARENT }
            val ordered = LinkedHashSet<GraphEdge>()
            for (read in issues) read.subIssues.forEach { ordered += GraphEdge(read.issue.key, it.key, EdgeKind.PARENT) }
            ordered += parentEdges
            // A sub-issue has one parent: keep the first one seen.
            val withParent = HashSet<IssueKey>()
            val parents = ordered.filter { withParent.add(it.to) }
            return IssueGraph(nodes, parents + edges.filter { it.kind == EdgeKind.BLOCKS })
        }
    }
}
