package io.github.natank25.api

import io.github.natank25.api.model.IssueRelations
import io.github.natank25.api.model.IssueWithRelations
import io.github.natank25.api.model.IssuesWithRelations
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.RelatedIssue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Sub-issues and "blocked by" dependencies of issues. */
class IssueRelationsApi(private val client: GitHubGraphQLClient) {
    companion object {
        /** The most issues the graph reads. */
        const val GRAPH_LIMIT = 1000
    }

    suspend fun relations(repo: RepoCoordinates, number: Int): IssueRelations {
        val issue = client.query("issues/issueRelations", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("number", number)
        }, RepositoryData.serializer(RelationsRepoDto.serializer())).repository?.issue
            ?: throw GitHubApiException(GitHubApiError.NotFound("Issue #$number not found in ${repo.fullName}"))
        return issue.toModel(client.server)
    }

    /**
     * The repository's issues ([openOnly] or all), newest first, each with its relations; at most [limit] issues,
     * read 50 at a time.
     */
    suspend fun issuesWithRelations(repo: RepoCoordinates, openOnly: Boolean, limit: Int = GRAPH_LIMIT): IssuesWithRelations {
        val issues = mutableListOf<IssueWithRelations>()
        var after: String? = null
        while (true) {
            val page = client.query("issues/issueGraph", buildJsonObject {
                put("owner", repo.owner)
                put("name", repo.name)
                if (openOnly) put("states", buildJsonArray { add("OPEN") })
                after?.let { put("after", it) }
            }, RepositoryData.serializer(GraphRepoDto.serializer())).repository?.issues
                ?: throw GitHubApiException(GitHubApiError.NotFound("Repository ${repo.fullName} not found"))
            issues += page.nodes.filterNotNull().map { it.toModel(client.server) }
            if (!page.pageInfo.hasNextPage || page.pageInfo.endCursor == null) return IssuesWithRelations(issues, truncated = false)
            if (issues.size >= limit) return IssuesWithRelations(issues.take(limit), truncated = true)
            after = page.pageInfo.endCursor
        }
    }

    suspend fun addSubIssue(issueId: String, subIssueId: String) = mutate("issues/addSubIssue", issueId, "subIssueId", subIssueId)

    suspend fun removeSubIssue(issueId: String, subIssueId: String) = mutate("issues/removeSubIssue", issueId, "subIssueId", subIssueId)

    suspend fun addBlockedBy(issueId: String, blockingIssueId: String) = mutate("issues/addBlockedBy", issueId, "blockingIssueId", blockingIssueId)

    suspend fun removeBlockedBy(issueId: String, blockingIssueId: String) =
        mutate("issues/removeBlockedBy", issueId, "blockingIssueId", blockingIssueId)

    private suspend fun mutate(query: String, issueId: String, otherName: String, otherId: String) {
        client.query(query, buildJsonObject {
            put("issueId", issueId)
            put(otherName, otherId)
        }, JsonObject.serializer())
    }
}

@Serializable
internal data class RelatedOwnerDto(val login: String)

@Serializable
internal data class RelatedRepositoryDto(val name: String, val owner: RelatedOwnerDto)

@Serializable
internal data class RelatedIssueDto(
    val id: String,
    val number: Int,
    val title: String,
    val state: IssueState,
    val stateReason: IssueStateReason? = null,
    val url: String,
    val repository: RelatedRepositoryDto,
) {
    fun toModel(server: GitHubServer) =
        RelatedIssue(id, RepoCoordinates(server, repository.owner.login, repository.name), number, title, state, stateReason, url)
}

@Serializable
internal data class RelatedConnectionDto(val totalCount: Int? = null, val nodes: List<RelatedIssueDto?> = emptyList())

@Serializable
internal data class SubIssuesSummaryDto(val total: Int = 0, val completed: Int = 0)

@Serializable
internal data class RelationsIssueDto(
    val id: String,
    val parent: RelatedIssueDto? = null,
    val subIssuesSummary: SubIssuesSummaryDto = SubIssuesSummaryDto(),
    val subIssues: RelatedConnectionDto = RelatedConnectionDto(),
    val blockedBy: RelatedConnectionDto = RelatedConnectionDto(),
    val blocking: RelatedConnectionDto = RelatedConnectionDto(),
) {
    fun toModel(server: GitHubServer): IssueRelations {
        val sub = subIssues.nodes.filterNotNull().map { it.toModel(server) }
        val blockedByIssues = blockedBy.nodes.filterNotNull().map { it.toModel(server) }
        val blockingIssues = blocking.nodes.filterNotNull().map { it.toModel(server) }
        return IssueRelations(
            issueId = id,
            parent = parent?.toModel(server),
            subIssues = sub,
            subIssuesTotal = maxOf(subIssuesSummary.total, sub.size),
            subIssuesCompleted = subIssuesSummary.completed,
            blockedBy = blockedByIssues,
            blockedByTotal = blockedBy.totalCount ?: blockedByIssues.size,
            blocking = blockingIssues,
            blockingTotal = blocking.totalCount ?: blockingIssues.size,
        )
    }
}

@Serializable
internal data class RelationsRepoDto(val issue: RelationsIssueDto? = null)

@Serializable
internal data class GraphIssueDto(
    val id: String,
    val number: Int,
    val title: String,
    val state: IssueState,
    val stateReason: IssueStateReason? = null,
    val url: String,
    val repository: RelatedRepositoryDto,
    val parent: RelatedIssueDto? = null,
    val subIssuesSummary: SubIssuesSummaryDto = SubIssuesSummaryDto(),
    val subIssues: RelatedConnectionDto = RelatedConnectionDto(),
    val blockedBy: RelatedConnectionDto = RelatedConnectionDto(),
    val blocking: RelatedConnectionDto = RelatedConnectionDto(),
) {
    fun toModel(server: GitHubServer): IssueWithRelations {
        val sub = subIssues.nodes.filterNotNull().map { it.toModel(server) }
        return IssueWithRelations(
            issue = RelatedIssueDto(id, number, title, state, stateReason, url, repository).toModel(server),
            parent = parent?.toModel(server),
            subIssues = sub,
            subIssuesTotal = maxOf(subIssuesSummary.total, sub.size),
            subIssuesCompleted = subIssuesSummary.completed,
            blockedBy = blockedBy.nodes.filterNotNull().map { it.toModel(server) },
            blocking = blocking.nodes.filterNotNull().map { it.toModel(server) },
        )
    }
}

@Serializable
internal data class GraphIssuesDto(val pageInfo: PageInfoDto, val nodes: List<GraphIssueDto?> = emptyList())

@Serializable
internal data class GraphRepoDto(val issues: GraphIssuesDto? = null)
