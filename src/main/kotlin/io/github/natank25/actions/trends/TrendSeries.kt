package io.github.natank25.actions.trends

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import java.time.Duration

/**
 * One run of the trend: [total] from its latest attempt's start to its last job's end, and each job's running time
 * by [jobKey] (a matrix's legs as one job: the slowest leg). [jobs] is null while they aren't loaded; [total] then
 * comes from the run alone. [counted]: a run that finished its work (success or failure), so it counts in the median.
 */
data class RunPoint(
    val run: WorkflowRun,
    val total: Duration?,
    val queued: Duration?,
    val perJob: Map<String, Duration>,
    val jobs: List<WorkflowJob>?,
) {
    val counted: Boolean get() = run.state == RunState.SUCCESS || run.state == RunState.FAILURE
}

/** A workflow's runs as a trend, oldest first. [jobKeys] by their median time, slowest first. No Swing. */
data class TrendSeries(val points: List<RunPoint>, val median: Duration?, val jobKeys: List<String>) {
    companion object {
        /** [runs] (any order) with the jobs loaded so far by run id, of every attempt. */
        fun of(runs: List<WorkflowRun>, jobs: Map<Long, List<WorkflowJob>>): TrendSeries {
            val points = runs.sortedBy { it.createdAt }.map { run -> point(run, jobs[run.id]) }
            val keys = points.flatMap { it.perJob.keys }.distinct()
                .sortedByDescending { key -> median(points.mapNotNull { it.perJob[key] }) ?: Duration.ZERO }
            return TrendSeries(points, median(points.filter { it.counted }.mapNotNull { it.total }), keys)
        }

        private fun point(run: WorkflowRun, all: List<WorkflowJob>?): RunPoint {
            val latest = all?.filter { it.attempt == run.attempt }?.takeIf { it.isNotEmpty() } ?: all
            val ran = latest.orEmpty().filter { it.state != RunState.SKIPPED && it.startedAt != null && it.completedAt != null }
            val start = run.startedAt ?: latest.orEmpty().mapNotNull { it.createdAt ?: it.startedAt }.minOrNull()
            val end = ran.maxOfOrNull { it.completedAt!! } ?: run.updatedAt.takeIf { all == null }
            val total = if (start != null && end != null && end >= start) Duration.between(start, end) else null
            val perJob = ran.groupBy { jobKey(it.name) }.mapValues { (_, legs) -> legs.maxOf { Duration.between(it.startedAt, it.completedAt) } }
            val queued = ran.mapNotNull { job -> job.createdAt?.let { Duration.between(it, job.startedAt).takeUnless(Duration::isNegative) } }
                .reduceOrNull(Duration::plus)
            return RunPoint(run, total, queued, perJob, all)
        }

        private val MATRIX_SUFFIX = Regex("""^(.*?) \(.*\)$""")

        /** A job's name across runs: a matrix leg's without its values, `test (ubuntu, 17)` is `test`. */
        fun jobKey(name: String): String {
            val caller = name.substringBefore(" / ")
            val inner = name.substringAfter(" / ", "")
            val base = MATRIX_SUFFIX.find(caller)?.groupValues?.get(1) ?: caller
            return if (inner.isEmpty()) base else "$base / $inner"
        }

        fun median(values: List<Duration>): Duration? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[middle] else sorted[middle - 1].plus(sorted[middle]).dividedBy(2)
        }
    }
}
