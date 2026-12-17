package io.github.natank25.api

import io.github.natank25.api.model.AnnotationLevel
import io.github.natank25.api.model.CheckAnnotation
import io.github.natank25.api.model.CheckRun
import io.github.natank25.api.model.RunState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** Check runs of a commit and their annotations, through REST. */
class ChecksApi(private val client: GitHubRestClient) {
    /** The latest run of each check on commit [sha]; a commit GitHub doesn't have fails with NotFound or 422. */
    suspend fun checkRuns(repo: RepoCoordinates, sha: String): List<CheckRun> {
        val response = client.call("GET", "/repos/${repo.fullName}/commits/$sha/check-runs", mapOf("per_page" to "100"))
        return client.decode(response, RestCheckRunsDto.serializer()).checkRuns.map { it.toModel() }
    }

    suspend fun annotations(repo: RepoCoordinates, checkRunId: Long): List<CheckAnnotation> {
        val response = client.call("GET", "/repos/${repo.fullName}/check-runs/$checkRunId/annotations", mapOf("per_page" to "100"))
        return client.decode(response, ListSerializer(RestAnnotationDto.serializer())).map { it.toModel() }
    }

    companion object {
        const val ACTIONS_APP = "github-actions"
    }
}

@Serializable
internal data class RestCheckRunsDto(@SerialName("check_runs") val checkRuns: List<RestCheckRunDto> = emptyList())

@Serializable
internal data class RestCheckOutputDto(@SerialName("annotations_count") val annotationsCount: Int = 0)

@Serializable
internal data class RestCheckAppDto(val slug: String? = null)

@Serializable
internal data class RestCheckRunDto(
    val id: Long,
    val name: String = "",
    val status: String? = null,
    val conclusion: String? = null,
    @SerialName("html_url") val htmlUrl: String? = null,
    val output: RestCheckOutputDto? = null,
    val app: RestCheckAppDto? = null,
) {
    fun toModel() = CheckRun(
        id = id,
        name = name,
        state = RunState.of(status, conclusion),
        url = htmlUrl.orEmpty(),
        annotationsCount = output?.annotationsCount ?: 0,
        fromActions = app?.slug == ChecksApi.ACTIONS_APP,
    )
}

@Serializable
internal data class RestAnnotationDto(
    val path: String = "",
    @SerialName("start_line") val startLine: Int = 1,
    @SerialName("end_line") val endLine: Int? = null,
    @SerialName("start_column") val startColumn: Int? = null,
    @SerialName("end_column") val endColumn: Int? = null,
    @SerialName("annotation_level") val annotationLevel: String? = null,
    val title: String? = null,
    val message: String = "",
    @SerialName("raw_details") val rawDetails: String? = null,
) {
    fun toModel(): CheckAnnotation {
        val start = startLine.coerceAtLeast(1)
        val end = (endLine ?: start).coerceAtLeast(start)
        return CheckAnnotation(
            path = path,
            startLine = start,
            endLine = end,
            startColumn = startColumn.takeIf { start == end },
            endColumn = endColumn.takeIf { start == end },
            level = AnnotationLevel.of(annotationLevel),
            title = title?.takeIf { it.isNotBlank() },
            message = message,
            rawDetails = rawDetails?.takeIf { it.isNotBlank() },
        )
    }
}
