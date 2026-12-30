package io.github.natank25.api

import io.github.natank25.api.model.SubjectState
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The state of issues and pull requests, [BATCH] per GraphQL request, for the notifications' icons: GitHub's
 * notifications say what they are about but not whether it is closed or merged.
 */
class SubjectStatesApi(private val client: GitHubGraphQLClient) {
    /** The state of each of [numbers] (at most [BATCH]) in [repository] ("owner/name"); a number GitHub doesn't know is left out. */
    suspend fun states(repository: String, numbers: List<Int>): Map<Int, SubjectState> {
        require(numbers.size in 1..BATCH) { "1 to $BATCH numbers, not ${numbers.size}" }
        val owner = repository.substringBefore('/')
        val name = repository.substringAfter('/')
        val variables = buildJsonObject {
            put("owner", owner)
            put("name", name)
            for (i in 0..<BATCH) put("n$i", numbers.getOrElse(i) { numbers[0] })
        }
        val found = client.query("notifications/subjectStates", variables, RepositoryData.serializer(SUBJECT_ALIASES))
            .repository ?: throw GitHubApiException(GitHubApiError.NotFound("Repository $repository not found"))
        return found.values.filterNotNull().mapNotNull { dto -> dto.number?.let { n -> stateOf(dto)?.let { n to it } } }.toMap()
    }

    companion object {
        const val BATCH = 25

        internal fun stateOf(dto: SubjectStateDto): SubjectState? = when (dto.typename) {
            "Issue" -> when (dto.state) {
                "OPEN" -> SubjectState.OPEN
                "CLOSED" -> if (dto.stateReason == "NOT_PLANNED" || dto.stateReason == "DUPLICATE") SubjectState.NOT_PLANNED else SubjectState.CLOSED
                else -> null
            }
            "PullRequest" -> when (dto.state) {
                "OPEN" -> if (dto.isDraft) SubjectState.DRAFT else SubjectState.OPEN
                "MERGED" -> SubjectState.MERGED
                "CLOSED" -> SubjectState.CLOSED
                else -> null
            }
            else -> null
        }
    }
}

@Serializable
internal data class SubjectStateDto(
    @SerialName("__typename") val typename: String = "",
    val number: Int? = null,
    val state: String? = null,
    val stateReason: String? = null,
    val isDraft: Boolean = false,
)

/** `repository { s0: issueOrPullRequest(...) s1: ... }`: aliases to issues and pull requests, null for unknown numbers. */
private val SUBJECT_ALIASES = MapSerializer(String.serializer(), SubjectStateDto.serializer().nullable)
