package io.github.natank25.api

import io.github.natank25.api.model.Artifact
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import io.github.natank25.api.model.Workflow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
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

    /**
     * The newest completed runs of [workflowId], of [branch] only when given. `exclude_pull_requests` only trims each
     * run's pull request list from the answer; it filters no run.
     */
    suspend fun workflowRuns(repo: RepoCoordinates, workflowId: Long, branch: String?, count: Int): List<WorkflowRun> {
        val query = buildMap {
            put("status", "completed")
            put("exclude_pull_requests", "true")
            put("per_page", count.coerceIn(1, 100).toString())
            if (branch != null) put("branch", branch)
        }
        val response = client.call("GET", "/repos/${repo.fullName}/actions/workflows/$workflowId/runs", query)
        return client.decode(response, RunsDto.serializer()).workflowRuns.map { it.toModel() }
    }

    /** The jobs of every attempt of the run (each job has its [WorkflowJob.attempt]), up to [MAX_JOB_PAGES] pages. */
    suspend fun jobsOfAllAttempts(repo: RepoCoordinates, runId: Long): List<WorkflowJob> {
        val jobs = mutableListOf<WorkflowJob>()
        for (page in 1..MAX_JOB_PAGES) {
            val response = client.call("GET", "/repos/${repo.fullName}/actions/runs/$runId/jobs",
                mapOf("filter" to "all", "per_page" to "100", "page" to page.toString()))
            jobs += client.decode(response, JobsDto.serializer()).jobs.map { it.toModel() }
            if (response.header("link")?.contains("rel=\"next\"") != true) break
        }
        return jobs.distinctBy { it.id }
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

    /** The repository's workflows, active or not. */
    suspend fun workflows(repo: RepoCoordinates): List<Workflow> {
        val response = client.call("GET", "/repos/${repo.fullName}/actions/workflows", mapOf("per_page" to "100"))
        return client.decode(response, WorkflowsDto.serializer()).workflows.map { Workflow(it.id, it.name, it.path, it.state) }
    }

    /** The text of [path] at [ref] (the default branch when null); null when it isn't there. */
    suspend fun fileText(repo: RepoCoordinates, path: String, ref: String?): String? {
        val response = try {
            client.call("GET", "/repos/${repo.fullName}/contents/$path", if (ref != null) mapOf("ref" to ref) else emptyMap())
        } catch (e: GitHubApiException) {
            if (e.error is GitHubApiError.NotFound) return null else throw e
        }
        val content = client.decode(response, ContentDto.serializer())
        if (content.encoding != "base64") return content.content
        return String(java.util.Base64.getMimeDecoder().decode(content.content.orEmpty()), Charsets.UTF_8)
    }

    suspend fun defaultBranch(repo: RepoCoordinates): String =
        client.decode(client.call("GET", "/repos/${repo.fullName}"), RepositoryRestDto.serializer()).defaultBranch

    /** Starts [workflowId] on [ref] with [inputs] (a `workflow_dispatch` event). */
    suspend fun dispatch(repo: RepoCoordinates, workflowId: Long, ref: String, inputs: Map<String, String>) {
        val body = buildJsonObject {
            put("ref", ref)
            putJsonObject("inputs") { inputs.forEach { (name, value) -> put(name, value) } }
        }
        client.call("POST", "/repos/${repo.fullName}/actions/workflows/$workflowId/dispatches", body = body)
    }

    /** One job, with its steps. */
    suspend fun job(repo: RepoCoordinates, jobId: Long): WorkflowJob {
        val response = client.call("GET", "/repos/${repo.fullName}/actions/jobs/$jobId")
        return client.decode(response, JobDto.serializer()).toModel()
    }

    /** The artifacts run [runId] uploaded, expired ones included. */
    suspend fun artifacts(repo: RepoCoordinates, runId: Long): List<Artifact> {
        val response = client.call("GET", "/repos/${repo.fullName}/actions/runs/$runId/artifacts", mapOf("per_page" to "100"))
        return client.decode(response, ArtifactsDto.serializer()).artifacts.map { it.toModel() }
    }

    /** Downloads artifact [artifactId]'s ZIP into [target]; [progress] gets the bytes written and the total when known. */
    suspend fun downloadArtifact(repo: RepoCoordinates, artifactId: Long, target: java.nio.file.Path, progress: (Long, Long?) -> Unit) =
        client.download("/repos/${repo.fullName}/actions/artifacts/$artifactId/zip", target, progress)

    /** The job's log as GitHub writes it (timestamps, colour codes); see [io.github.natank25.actions.JobLogs]. */
    suspend fun jobLog(repo: RepoCoordinates, jobId: Long): String =
        client.call("GET", "/repos/${repo.fullName}/actions/jobs/$jobId/logs").body

    companion object {
        const val PAGE_SIZE = 30
        const val MAX_JOB_PAGES = 5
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
    @SerialName("workflow_id") val workflowId: Long = 0,
    val path: String = "",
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
        workflowId = workflowId,
        path = path,
    )
}

@Serializable
internal data class JobsDto(val jobs: List<JobDto> = emptyList())

@Serializable
internal data class ArtifactsDto(val artifacts: List<ArtifactDto> = emptyList())

@Serializable
internal data class ArtifactDto(
    val id: Long,
    val name: String = "",
    @SerialName("size_in_bytes") val sizeInBytes: Long = 0,
    val expired: Boolean = false,
    @SerialName("expires_at") val expiresAt: String? = null,
) {
    fun toModel() = Artifact(id, name, sizeInBytes, expired, instant(expiresAt))
}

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
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("run_attempt") val runAttempt: Int = 1,
) {
    fun toModel() = WorkflowJob(id, name, RunState.of(status, conclusion), instant(startedAt), instant(completedAt), htmlUrl.orEmpty(),
        steps.map { it.toModel() }, instant(createdAt), runAttempt)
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

@Serializable
internal data class WorkflowDto(val id: Long, val name: String = "", val path: String = "", val state: String = "")

@Serializable
internal data class WorkflowsDto(val workflows: List<WorkflowDto> = emptyList())

@Serializable
internal data class ContentDto(val content: String? = null, val encoding: String? = null)

@Serializable
internal data class RepositoryRestDto(@SerialName("default_branch") val defaultBranch: String)
