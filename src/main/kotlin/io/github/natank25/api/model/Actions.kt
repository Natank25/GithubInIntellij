package io.github.natank25.api.model

import java.time.Duration
import java.time.Instant

/** A run's, job's or step's state, from GitHub's `status` and, once completed, `conclusion`. */
enum class RunState {
    QUEUED, WAITING, IN_PROGRESS, SUCCESS, FAILURE, CANCELLED, SKIPPED, NEUTRAL;

    val finished: Boolean get() = this != QUEUED && this != WAITING && this != IN_PROGRESS

    companion object {
        fun of(status: String?, conclusion: String?): RunState = when (status) {
            "queued", "requested", "pending" -> QUEUED
            "waiting", "action_required" -> WAITING
            "in_progress" -> IN_PROGRESS
            else -> when (conclusion) {
                "success" -> SUCCESS
                "failure", "timed_out", "startup_failure" -> FAILURE
                "cancelled" -> CANCELLED
                "skipped" -> SKIPPED
                "action_required" -> WAITING
                null -> if (status == "completed") NEUTRAL else QUEUED
                else -> NEUTRAL
            }
        }

        /** "45s", "2m 14s", "1h 3m"; null without a start. */
        fun duration(start: Instant?, end: Instant?): String? {
            start ?: return null
            end ?: return null
            val seconds = Duration.between(start, end).seconds.coerceAtLeast(0)
            return when {
                seconds < 60 -> "${seconds}s"
                seconds < 3600 -> "${seconds / 60}m ${seconds % 60}s"
                else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
            }
        }
    }
}

/**
 * A workflow run. [title] is the run's own (the commit message or pull request title); [workflow] the workflow's
 * name; [branch] may be null (tags, some events). [path] is the workflow file (`.github/workflows/build.yml`).
 */
data class WorkflowRun(
    val id: Long,
    val workflow: String,
    val title: String,
    val number: Int,
    val attempt: Int,
    val event: String,
    val state: RunState,
    val branch: String?,
    val sha: String,
    val url: String,
    val actor: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val startedAt: Instant?,
    val workflowId: Long = 0,
    val path: String = "",
)

data class WorkflowStep(val number: Int, val name: String, val state: RunState, val startedAt: Instant?, val completedAt: Instant?)

/**
 * A job of a run's attempt. [createdAt] is when it could start (its `needs` finished), so [createdAt] to
 * [startedAt] is the wait for a runner; [attempt] is the run attempt it belongs to.
 */
data class WorkflowJob(
    val id: Long,
    val name: String,
    val state: RunState,
    val startedAt: Instant?,
    val completedAt: Instant?,
    val url: String,
    val steps: List<WorkflowStep>,
    val createdAt: Instant? = null,
    val attempt: Int = 1,
)

/** A file a run uploaded; [expired] ones can't be downloaded any more. */
data class Artifact(val id: Long, val name: String, val sizeInBytes: Long, val expired: Boolean, val expiresAt: Instant?)

/** A workflow file of the repository. [state] is GitHub's: `active`, `disabled_manually`, … */
data class Workflow(val id: Long, val name: String, val path: String, val state: String) {
    val active: Boolean get() = state == "active"
}
