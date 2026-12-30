package io.github.natank25.actions.graphs

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import java.time.Instant

/**
 * A node of the job graph: a job of the workflow file with the API's [jobs] for it (several for a matrix or a
 * reusable workflow: a [group]), or an API job the file doesn't explain. [needs] are keys of other nodes.
 */
data class GraphNode(val key: String, val title: String, val jobs: List<WorkflowJob>, val needs: List<String>, val group: Boolean) {
    /** The worst of its jobs' states; a job of the file GitHub hasn't listed yet is queued. */
    val state: RunState get() = STATE_ORDER.firstOrNull { s -> jobs.any { it.state == s } } ?: RunState.QUEUED

    val passed: Int get() = jobs.count { it.state == RunState.SUCCESS }
    val startedAt: Instant? get() = jobs.mapNotNull { it.startedAt }.minOrNull()

    /** When its last job ended; null while one hasn't. */
    val completedAt: Instant? get() = if (jobs.isEmpty() || jobs.any { it.completedAt == null }) null else jobs.maxOf { it.completedAt!! }

    private companion object {
        val STATE_ORDER = listOf(RunState.FAILURE, RunState.IN_PROGRESS, RunState.WAITING, RunState.QUEUED, RunState.CANCELLED,
            RunState.NEUTRAL, RunState.SUCCESS, RunState.SKIPPED)
    }
}

/** Why the graph has no edges: the workflow file is being read, isn't there, can't be parsed or couldn't be read. */
enum class GraphNote { LOADING, NO_FILE, UNREADABLE, FAILED }

/**
 * A run's jobs as a graph: [layers] of node keys, left to right, each job after the jobs it needs. Without the
 * workflow file ([note] set), one layer of the jobs in start order. No Swing.
 */
data class JobGraph(val nodes: Map<String, GraphNode>, val layers: List<List<String>>, val note: GraphNote?) {
    /** The node holding the API job [jobId]. */
    fun nodeOf(jobId: Long): GraphNode? = nodes.values.firstOrNull { node -> node.jobs.any { it.id == jobId } }

    /**
     * The chain of needs that decided the run's length, first to last: from the node that ended last, back each time
     * to the needed node that ended last. Empty while a node hasn't ended, or without needs.
     */
    val criticalPath: List<String> by lazy {
        val withJobs = nodes.values.filter { it.jobs.isNotEmpty() }
        if (note != null || withJobs.isEmpty() || withJobs.any { it.completedAt == null }) return@lazy emptyList()
        val path = mutableListOf<String>()
        var current: GraphNode? = withJobs.maxBy { it.completedAt!! }
        while (current != null && current.key !in path) {
            path += current.key
            val start = current.startedAt
            current = current.needs.mapNotNull(nodes::get)
                .filter { it.completedAt != null && (start == null || it.completedAt!! <= start) }
                .maxByOrNull { it.completedAt!! }
        }
        if (path.size < 2) emptyList() else path.reversed()
    }

    /** The API jobs on the critical path: per node, the job that ended last. */
    val criticalJobIds: Set<Long> by lazy {
        criticalPath.mapNotNull { key -> nodes[key]?.jobs?.filter { it.completedAt != null }?.maxByOrNull { it.completedAt!! }?.id }.toSet()
    }

    companion object {
        /** The graph of [jobs] laid out by [file]'s needs; null [file]: [note] says why there is none. */
        fun of(file: List<FileJob>?, jobs: List<WorkflowJob>, note: GraphNote? = null): JobGraph {
            if (file == null) {
                val ordered = jobs.sortedWith(compareBy<WorkflowJob> { it.startedAt ?: Instant.MAX }.thenBy { it.id })
                val nodes = ordered.associate { job -> apiKey(job) to GraphNode(apiKey(job), job.name, listOf(job), emptyList(), false) }
                return JobGraph(nodes, listOf(nodes.keys.toList()), note ?: GraphNote.NO_FILE)
            }
            val matched = JobMatching.match(file, jobs)
            val ids = file.map { it.id }.toSet()
            val nodes = LinkedHashMap<String, GraphNode>()
            for (fileJob in file) {
                val its = jobs.filter { matched[it.id] == fileJob.id }
                val title = fileJob.name?.takeUnless { "\${{" in it } ?: its.singleOrNull()?.name ?: fileJob.id
                nodes[fileJob.id] = GraphNode(fileJob.id, title, its, fileJob.needs.filter { it in ids }, fileJob.matrix || fileJob.uses != null)
            }
            for (job in jobs) if (job.id !in matched) nodes[apiKey(job)] = GraphNode(apiKey(job), job.name, listOf(job), emptyList(), false)
            return JobGraph(nodes, layers(nodes), null)
        }

        private fun apiKey(job: WorkflowJob) = "job:${job.id}"

        /** Layers by the longest chain of needs; in a layer, the file's order, then near the nodes they need. */
        private fun layers(nodes: Map<String, GraphNode>): List<List<String>> {
            val depth = HashMap<String, Int>()
            fun depthOf(key: String, visiting: MutableSet<String>): Int {
                depth[key]?.let { return it }
                if (!visiting.add(key)) return 0 // a cycle: GitHub refuses those, don't loop
                val d = nodes[key]?.needs.orEmpty().maxOfOrNull { depthOf(it, visiting) + 1 } ?: 0
                visiting.remove(key)
                depth[key] = d
                return d
            }
            nodes.keys.forEach { depthOf(it, HashSet()) }
            val order = nodes.keys.withIndex().associate { it.value to it.index }
            val layers = nodes.keys.groupBy { depth.getValue(it) }.toSortedMap().values.map { it.toMutableList() }
            for (i in 1 until layers.size) {
                val previous = layers[i - 1].withIndex().associate { it.value to it.index }
                layers[i].sortWith(compareBy<String> { key ->
                    val positions = nodes.getValue(key).needs.mapNotNull(previous::get)
                    if (positions.isEmpty()) Double.MAX_VALUE else positions.average()
                }.thenBy { order.getValue(it) })
            }
            return layers
        }
    }
}

/**
 * Which job of the workflow file each API job is, since the API doesn't say: an API job's name is the file job's
 * `name:` with its expressions evaluated (else its id), a matrix leg adds ` (value, …)`, and a reusable workflow's
 * jobs are `caller / inner`. The most specific pattern wins; a tie leaves the job unmatched. No Swing.
 */
object JobMatching {
    fun match(file: List<FileJob>, jobs: List<WorkflowJob>): Map<Long, String> {
        val patterns = file.map { it to pattern(it) }
        return jobs.mapNotNull { job ->
            val candidates = patterns.filter { (_, p) -> p.regex.matches(job.name) }
            val best = candidates.maxOfOrNull { it.second.literal } ?: return@mapNotNull null
            candidates.filter { it.second.literal == best }.singleOrNull()?.let { job.id to it.first.id }
        }.toMap()
    }

    private class Pattern(val regex: Regex, val literal: Int)

    private val EXPRESSION = Regex("""\$\{\{.*?}}""")

    private fun pattern(job: FileJob): Pattern {
        val template = job.name ?: job.id
        val literals = EXPRESSION.split(template)
        val body = literals.joinToString(".*?") { Regex.escape(it) }
        val matrix = if (job.matrix) """( \(.+\))?""" else ""
        val reusable = if (job.uses != null) "( / .+)?" else ""
        return Pattern(Regex("^$body$matrix$reusable$"), literals.sumOf { it.length })
    }
}
