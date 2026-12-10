package io.github.natank25.api

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.Page
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Issue reads against one repository's server. Stateless; caching lives in `IssuesRepository`. */
class IssuesApi(private val client: GitHubGraphQLClient) {

    /**
     * Runs a GitHub issue search. [query] is GitHub search syntax and should contain `repo:` and `is:issue`;
     * pull requests in the results are dropped.
     */
    suspend fun searchIssues(query: String, first: Int = DEFAULT_PAGE_SIZE, after: String? = null): Page<Issue> {
        val data = client.query("issues/searchIssues", buildJsonObject {
            put("query", query)
            put("first", first)
            put("after", after)
        }, SearchData.serializer())
        val search = data.search
        // Search nodes are a union; anything that is not an Issue (a pull request) comes back as an empty object.
        val issues = search.nodes
            .filter { it is JsonObject && "id" in it }
            .map { GitHubJson.decodeFromJsonElement(IssueDto.serializer(), it).toModel() }
        return Page(issues, search.issueCount, search.pageInfo.hasNextPage, search.pageInfo.endCursor)
    }

    suspend fun labels(repo: RepoCoordinates): List<Label> =
        fetchAll { after -> repositoryConnection(repo, "repository/labels", after, RepositoryData.serializer(LabelsRepo.serializer())) { it.labels } }
            .map { it.toModel() }

    suspend fun assignableUsers(repo: RepoCoordinates): List<Actor> =
        fetchAll { after ->
            repositoryConnection(repo, "repository/assignableUsers", after, RepositoryData.serializer(AssignableUsersRepo.serializer())) { it.assignableUsers }
        }.map { it.toModel() }

    suspend fun openMilestones(repo: RepoCoordinates): List<Milestone> =
        fetchAll { after -> repositoryConnection(repo, "repository/milestones", after, RepositoryData.serializer(MilestonesRepo.serializer())) { it.milestones } }
            .map { it.toModel() }

    /** The issue with its description and complete timeline (all pages, up to 1000 items). */
    suspend fun issueDetail(repo: RepoCoordinates, number: Int): IssueDetail {
        var first: JsonObject? = null
        val nodes = fetchAll { after ->
            val data = client.query("issues/issueDetail", buildJsonObject {
                put("owner", repo.owner)
                put("name", repo.name)
                put("number", number)
                put("after", after)
            }, RepositoryData.serializer(IssueDetailRepo.serializer()))
            val issue = data.repository?.issue
                ?: throw GitHubApiException(GitHubApiError.NotFound("Issue #$number not found in ${repo.fullName}"))
            if (first == null) first = issue
            GitHubJson.decodeFromJsonElement(IssueBodyDto.serializer(), issue).timelineItems
        }
        val issueJson = first!!
        val body = GitHubJson.decodeFromJsonElement(IssueBodyDto.serializer(), issueJson)
        return IssueDetail(
            issue = GitHubJson.decodeFromJsonElement(IssueDto.serializer(), issueJson).toModel(),
            body = body.body,
            bodyLastEditedAt = body.lastEditedAt,
            viewerCanUpdate = body.viewerCanUpdate,
            timeline = nodes.mapNotNull(::parseTimelineItem),
        )
    }

    suspend fun addComment(issueId: String, body: String): IssueComment =
        client.query("issues/addComment", buildJsonObject {
            put("subjectId", issueId)
            put("body", body)
        }, AddCommentData.serializer()).addComment.commentEdge.node.toModel()

    suspend fun updateComment(commentId: String, body: String): IssueComment =
        client.query("issues/updateComment", buildJsonObject {
            put("id", commentId)
            put("body", body)
        }, UpdateCommentData.serializer()).updateIssueComment.issueComment.toModel()

    suspend fun deleteComment(commentId: String) {
        client.query("issues/deleteComment", buildJsonObject { put("id", commentId) }, DeleteCommentData.serializer())
    }

    private suspend fun <R, T> repositoryConnection(
        repo: RepoCoordinates,
        queryName: String,
        after: String?,
        deserializer: KSerializer<RepositoryData<R>>,
        select: (R) -> ConnectionDto<T>,
    ): ConnectionDto<T> {
        val data = client.query(queryName, buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("after", after)
        }, deserializer)
        val repository = data.repository
            ?: throw GitHubApiException(GitHubApiError.NotFound("Repository ${repo.fullName} not found"))
        return select(repository)
    }

    companion object {
        const val DEFAULT_PAGE_SIZE = 30

        /** Follows cursors until the last page, stopping after [maxPages] to bound huge repositories. */
        internal suspend fun <T> fetchAll(maxPages: Int = 10, fetch: suspend (after: String?) -> ConnectionDto<T>): List<T> {
            val result = mutableListOf<T>()
            var after: String? = null
            repeat(maxPages) {
                val page = fetch(after)
                result += page.nodes
                val info = page.pageInfo ?: return result
                if (!info.hasNextPage || info.endCursor == null) return result
                after = info.endCursor
            }
            return result
        }
    }
}

@Serializable
private data class SearchDto(val issueCount: Int, val pageInfo: PageInfoDto, val nodes: List<JsonElement> = emptyList())

@Serializable
private data class SearchData(val search: SearchDto)

@Serializable
internal data class RepositoryData<R>(val repository: R? = null)

@Serializable
internal data class LabelsRepo(val labels: ConnectionDto<LabelDto>)

@Serializable
internal data class AssignableUsersRepo(val assignableUsers: ConnectionDto<ActorDto>)

@Serializable
internal data class MilestonesRepo(val milestones: ConnectionDto<MilestoneDto>)

