package io.github.natank25.actions.trends

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun

/**
 * A job in one run: [attempts] are its states attempt by attempt (a matrix's legs as the worst of them), the last
 * one its result; empty when the job wasn't in the run, or the run's jobs aren't loaded ([loaded]).
 */
data class JobResult(val run: WorkflowRun, val attempts: List<RunState>, val loaded: Boolean) {
    val state: RunState? get() = attempts.lastOrNull()

    /** It failed, then passed when the run was attempted again. */
    val passedOnRetry: Boolean get() = attempts.size > 1 && attempts.last() == RunState.SUCCESS && RunState.FAILURE in attempts.dropLast(1)
}

/**
 * One job over a trend's runs (oldest first): its [failureRate] among the runs it finished (success or failure;
 * null without any), and [flakyRuns], where it failed and passed on the same commit: in two attempts of a run,
 * or in two runs of the same `head_sha`.
 */
data class JobHistory(val key: String, val results: List<JobResult>, val failureRate: Double?, val flakyRuns: Set<Long>) {
    val flaky: Boolean get() = flakyRuns.isNotEmpty()
}

/** Each job's history over a [TrendSeries]. No Swing. */
object JobReliability {
    private val WORST = listOf(RunState.FAILURE, RunState.CANCELLED, RunState.IN_PROGRESS, RunState.WAITING, RunState.QUEUED,
        RunState.NEUTRAL, RunState.SUCCESS, RunState.SKIPPED)

    /** The jobs in [TrendSeries.jobKeys]'s order, then those that never ran (only skipped). */
    fun of(series: TrendSeries): List<JobHistory> {
        val keys = (series.jobKeys + series.points.flatMap { p -> p.jobs.orEmpty().map { TrendSeries.jobKey(it.name) } }).distinct()
        return keys.map { key -> history(key, series.points) }
    }

    private fun history(key: String, points: List<RunPoint>): JobHistory {
        val results = points.map { point ->
            val jobs = point.jobs
            JobResult(point.run, jobs?.let { attempts(key, it) }.orEmpty(), jobs != null)
        }
        val finished = results.mapNotNull { it.state }.filter { it == RunState.SUCCESS || it == RunState.FAILURE }
        val rate = if (finished.isEmpty()) null else finished.count { it == RunState.FAILURE }.toDouble() / finished.size
        val flaky = results.filter { it.passedOnRetry }.map { it.run.id }.toMutableSet()
        results.filter { it.state == RunState.SUCCESS || it.state == RunState.FAILURE }.groupBy { it.run.sha }.values
            .filter { same -> same.any { it.state == RunState.FAILURE } && same.any { it.state == RunState.SUCCESS } }
            .forEach { same -> flaky += same.map { it.run.id } }
        return JobHistory(key, results, rate, flaky)
    }

    /** The job's state in each attempt it ran in, oldest first; legs of one attempt as the worst of them. */
    private fun attempts(key: String, jobs: List<WorkflowJob>): List<RunState> =
        jobs.filter { TrendSeries.jobKey(it.name) == key }.groupBy { it.attempt }.toSortedMap().values
            .map { legs -> WORST.first { s -> legs.any { it.state == s } } }
}
