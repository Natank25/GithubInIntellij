package io.github.natank25.api

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Instant

/** GitHub Actions workflow runs of a repository, through REST. */
class ActionsApi(private val client: GitHubRestClient) {
    /** The newest runs, of [branch] only when given. */
    suspend fun runs(repo: RepoCoordinates, branch: String?, count: Int = PAGE_SIZE): List<WorkflowRun> {
        val query = buildMap {
            put("per_page", count.toString())
            if (branch != null) put("branch", branch)
        }
        val response = client.call("GET", "/repos/${repo.fullName}/actions/runs", query)
        return client.decode(response, RunsDto.serializer()).workflowRuns.map { it.toModel() }
    }

    /** The run's jobs in its latest attempt, with their steps. */
    suspend fun jobs(repo: RepoCoordinates, runId: Long): List<WorkflowJob> {
        val response = client.call("GET", "/repos/${repo.fullName}/actions/runs/$runId/jobs", mapOf("filter" to "latest", "per_page" to "100"))
        return client.decode(response, JobsDto.serializer()).jobs.map { it.toModel() }
    }

    suspend fun rerun(repo: RepoCoordinates, runId: Long, failedOnly: Boolean) {
        client.call("POST", "/repos/${repo.fullName}/actions/runs/$runId/${if (failedOnly) "rerun-failed-jobs" else "rerun"}")
    }

    /** Re-runs one job (and the jobs that depend on it). */
    suspend fun rerunJob(repo: RepoCoordinates, jobId: Long) {
        client.call("POST", "/repos/${repo.fullName}/actions/jobs/$jobId/rerun")
    }

    suspend fun cancel(repo: RepoCoordinates, runId: Long) {
        client.call("POST", "/repos/${repo.fullName}/actions/runs/$runId/cancel")
    }

    /** The job's log as GitHub writes it (timestamps, colour codes); see [io.github.natank25.actions.JobLogs]. */
    suspend fun jobLog(repo: RepoCoordinates, jobId: Long): String =
        client.call("GET", "/repos/${repo.fullName}/actions/jobs/$jobId/logs").body

    companion object {
        const val PAGE_SIZE = 30
    }
}

private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

@Serializable
internal data class RunsDto(@SerialName("workflow_runs") val workflowRuns: List<RunDto> = emptyList())

@Serializable
internal data class RunActorDto(val login: String)

@Serializable
internal data class RunDto(
    val id: Long,
    val name: String? = null,
    @SerialName("display_title") val displayTitle: String? = null,
    @SerialName("run_number") val runNumber: Int = 0,
    @SerialName("run_attempt") val runAttempt: Int = 1,
    val event: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    @SerialName("head_branch") val headBranch: String? = null,
    @SerialName("head_sha") val headSha: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    val actor: RunActorDto? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    @SerialName("run_started_at") val runStartedAt: String? = null,
) {
    fun toModel() = WorkflowRun(
        id = id,
        workflow = name.orEmpty(),
        title = displayTitle ?: name.orEmpty(),
        number = runNumber,
        attempt = runAttempt,
        event = event,
        state = RunState.of(status, conclusion),
        branch = headBranch,
        sha = headSha,
        url = htmlUrl,
        actor = actor?.login,
        createdAt = Instant.parse(createdAt),
        updatedAt = Instant.parse(updatedAt),
        startedAt = instant(runStartedAt),
    )
}

@Serializable
internal data class JobsDto(val jobs: List<JobDto> = emptyList())

@Serializable
internal data class JobDto(
    val id: Long,
    val name: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val steps: List<StepDto> = emptyList(),
) {
    fun toModel() = WorkflowJob(id, name, RunState.of(status, conclusion), instant(startedAt), instant(completedAt), htmlUrl.orEmpty(),
        steps.map { it.toModel() })
}

@Serializable
internal data class StepDto(
    val number: Int = 0,
    val name: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("completed_at") val completedAt: String? = null,
) {
    fun toModel() = WorkflowStep(number, name, RunState.of(status, conclusion), instant(startedAt), instant(completedAt))
}
