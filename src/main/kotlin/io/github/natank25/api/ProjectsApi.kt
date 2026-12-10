package io.github.natank25.api

import io.github.natank25.api.IssuesApi.Companion.fetchAll
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.SingleSelectField
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * GitHub Projects (v2). Reading needs the token's `read:project` scope and changing items needs `project`;
 * without them GitHub answers with [GitHubApiError.MissingScopes].
 */
class ProjectsApi(private val client: GitHubGraphQLClient) {
    /** Open projects linked to the repository, then the other open projects of its owner. */
    suspend fun projects(repo: RepoCoordinates): List<ProjectSummary> {
        val data = client.query("projects/repositoryProjects", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
        }, RepositoryData.serializer(RepositoryProjectsRepo.serializer())).repository
            ?: throw GitHubApiException(GitHubApiError.NotFound("Repository ${repo.fullName} not found"))
        val all = data.projectsV2.nodes + data.owner?.projectsV2?.nodes.orEmpty()
        return all.filter { !it.closed }.distinctBy { it.id }.map { it.toModel() }
    }

    suspend fun singleSelectFields(projectId: String): List<SingleSelectField> =
        client.query("projects/projectFields", buildJsonObject { put("projectId", projectId) },
            NodeData.serializer(ProjectFieldsNode.serializer())).node?.singleSelectFields()
            ?: throw GitHubApiException(GitHubApiError.NotFound("Project not found"))

    /** Every item that isn't archived (up to 1000), with its option in the field named [fieldName]. */
    suspend fun items(projectId: String, fieldName: String): List<ProjectItem> =
        fetchAll { after ->
            client.query("projects/projectItems", buildJsonObject {
                put("projectId", projectId)
                put("fieldName", fieldName)
                put("after", after)
            }, NodeData.serializer(ProjectItemsNode.serializer())).node?.items
                ?: throw GitHubApiException(GitHubApiError.NotFound("Project not found"))
        }.mapNotNull { it.toModel() }

    /** Sets the item's option in the field, or clears the field when [optionId] is null. */
    suspend fun setOption(projectId: String, itemId: String, fieldId: String, optionId: String?) {
        val variables = buildJsonObject {
            put("projectId", projectId)
            put("itemId", itemId)
            put("fieldId", fieldId)
            if (optionId != null) put("optionId", optionId)
        }
        if (optionId != null) client.query("projects/setItemOption", variables, SetItemOptionData.serializer())
        else client.query("projects/clearItemField", variables, ClearItemFieldData.serializer())
    }
}
