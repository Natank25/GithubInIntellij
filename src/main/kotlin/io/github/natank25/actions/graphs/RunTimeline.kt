package io.github.natank25.actions.graphs

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import java.time.Duration
import java.time.Instant

/** A part of a bar, as offsets from the timeline's start; [ongoing]: it ends now and keeps growing. */
data class Span(val start: Duration, val end: Duration, val ongoing: Boolean = false) {
    val length: Duration get() = end - start
}

/** A step of a job: [span] is null when the step has no times (skipped, not reached). */
data class StepRow(val step: WorkflowStep, val span: Span?)

/**
 * A job: [queued] is the wait for a runner (from when its `needs` finished to its start), [running] its work;
 * either is null when GitHub gave no times for it. [slowestStep] is the index in [steps] of the longest step.
 */
data class JobRow(val job: WorkflowJob, val queued: Span?, val running: Span?, val steps: List<StepRow>, val slowestStep: Int?)

/**
 * A run's jobs on one time axis from [start], as long as [length]. [now] is set while something still runs, as an
 * offset (the "now" line). No Swing.
 */
data class RunTimeline(val start: Instant, val length: Duration, val rows: List<JobRow>, val now: Duration?) {
    companion object {
        /**
         * The timeline of [jobs] (of [run], when known), at [now]. The axis starts at the earliest time known: the
         * attempt's start, or a job's when a re-run of failed jobs kept jobs of an earlier attempt. Jobs in start
         * order, those not started yet last. Null while no job has a time (none started or waiting yet).
         */
        fun of(run: WorkflowRun?, jobs: List<WorkflowJob>, now: Instant): RunTimeline? {
            val jobTimes = jobs.flatMap { listOfNotNull(it.createdAt, it.startedAt) }
            if (jobTimes.isEmpty()) return null
            val start = (jobTimes + listOfNotNull(run?.startedAt)).min()
            val running = jobs.any { !it.state.finished } || run?.state?.finished == false
            fun offset(at: Instant) = Duration.between(start, at).coerceAtLeast(Duration.ZERO)
            fun span(from: Instant?, to: Instant?, unfinished: Boolean): Span? {
                from ?: return null
                val end = to ?: if (unfinished) now else return null
                if (end < from) return null
                return Span(offset(from), offset(end), ongoing = to == null)
            }
            val rows = jobs
                .sortedWith(compareBy<WorkflowJob> { it.startedAt ?: Instant.MAX }.thenBy { it.createdAt ?: Instant.MAX }.thenBy { it.id })
                .map { job ->
                    val unfinished = !job.state.finished
                    val steps = job.steps.map { step -> StepRow(step, span(step.startedAt, step.completedAt, !step.state.finished && unfinished)) }
                    JobRow(
                        job = job,
                        queued = span(job.createdAt, job.startedAt, job.startedAt == null && unfinished),
                        running = span(job.startedAt, job.completedAt, unfinished),
                        steps = steps,
                        slowestStep = steps.withIndex().filter { it.value.span?.length?.isPositive() == true }
                            .maxByOrNull { it.value.span!!.length }?.index,
                    )
                }
            val ends = rows.flatMap { listOfNotNull(it.queued?.end, it.running?.end) + it.steps.mapNotNull { s -> s.span?.end } }
            val nowOffset = if (running) offset(now) else null
            val length = (ends + listOfNotNull(nowOffset)).maxOrNull() ?: Duration.ZERO
            return RunTimeline(start, length, rows, nowOffset)
        }

        private val TICK_STEPS = listOf(1L, 2, 5, 10, 15, 30, 60, 120, 300, 600, 900, 1800, 3600, 7200, 10800, 21600, 43200, 86400)
            .map(Duration::ofSeconds)

        /** The spacing of the axis's ticks: the smallest round step at least [minPixels] apart over [pixels]. */
        fun tickStep(length: Duration, pixels: Int, minPixels: Int): Duration {
            if (pixels <= 0 || length <= Duration.ZERO) return TICK_STEPS.first()
            val perPixel = length.toMillis().toDouble() / pixels
            return TICK_STEPS.firstOrNull { it.toMillis() / perPixel >= minPixels } ?: TICK_STEPS.last()
        }

        /** "0s", "45s", "2m", "2m 30s", "1h", "1h 5m": a tick's label or a part's length. */
        fun text(duration: Duration): String {
            val seconds = duration.seconds.coerceAtLeast(0)
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            val s = seconds % 60
            return when {
                h > 0 -> if (m > 0) "${h}h ${m}m" else "${h}h"
                m > 0 -> if (s > 0) "${m}m ${s}s" else "${m}m"
                else -> "${s}s"
            }
        }
    }
}

/** A row's state color group, for painting; no Swing colors here. */
enum class StateTone { SUCCESS, FAILURE, RUNNING, WAITING, MUTED;

    companion object {
        fun of(state: RunState): StateTone = when (state) {
            RunState.SUCCESS -> SUCCESS
            RunState.FAILURE -> FAILURE
            RunState.IN_PROGRESS -> RUNNING
            RunState.QUEUED, RunState.WAITING -> WAITING
            RunState.CANCELLED, RunState.SKIPPED, RunState.NEUTRAL -> MUTED
        }
    }
}
