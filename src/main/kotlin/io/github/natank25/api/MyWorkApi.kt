package io.github.natank25.api

import io.github.natank25.api.model.MyWork
import io.github.natank25.api.model.WorkItem
import io.github.natank25.api.model.WorkSection
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** The signed-in user's open work across every repository on the server, in one GraphQL request of three searches. */
class MyWorkApi(private val client: GitHubGraphQLClient) {
    suspend fun myWork(first: Int = PAGE_SIZE): MyWork {
        val data = client.query("user/myWork", buildJsonObject {
            put("reviewQuery", REVIEW_QUERY)
            put("authoredQuery", AUTHORED_QUERY)
            put("assignedQuery", ASSIGNED_QUERY)
            put("first", first)
        }, MyWorkDto.serializer())
        return MyWork(section(data.reviewRequests), section(data.authored), section(data.assigned))
    }

    private fun section(dto: MyWorkResultsDto) = WorkSection(dto.nodes.mapNotNull(::item), dto.issueCount)

    private fun item(node: JsonElement): WorkItem? {
        val obj = node as? JsonObject ?: return null
        val repository = obj["repository"]?.let { GitHubJson.decodeFromJsonElement(WorkRepositoryDto.serializer(), it) } ?: return null
        val repo = RepoCoordinates(client.server, repository.owner.login, repository.name)
        return when (obj["__typename"]?.jsonPrimitive?.content) {
            "Issue" -> WorkItem.IssueItem(repo, GitHubJson.decodeFromJsonElement(IssueDto.serializer(), obj).toModel())
            "PullRequest" -> WorkItem.PullRequestItem(repo, GitHubJson.decodeFromJsonElement(PullRequestDto.serializer(), obj).toModel())
            else -> null
        }
    }

    companion object {
        const val PAGE_SIZE = 50
        const val REVIEW_QUERY = "is:open is:pr review-requested:@me archived:false sort:updated-desc"
        const val AUTHORED_QUERY = "is:open is:pr author:@me archived:false sort:updated-desc"
        const val ASSIGNED_QUERY = "is:open is:issue assignee:@me archived:false sort:updated-desc"
    }
}

@Serializable
internal data class MyWorkResultsDto(val issueCount: Int = 0, val nodes: List<JsonElement> = emptyList())

@Serializable
internal data class MyWorkDto(val reviewRequests: MyWorkResultsDto, val authored: MyWorkResultsDto, val assigned: MyWorkResultsDto)

@Serializable
internal data class WorkOwnerDto(val login: String)

@Serializable
internal data class WorkRepositoryDto(val name: String, val owner: WorkOwnerDto)
