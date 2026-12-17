package io.github.natank25.api

import io.github.natank25.api.IssuesApi.Companion.fetchAll
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonArray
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

    /** Every field of the project, in its order (GitHub's own fields included). */
    suspend fun fields(projectId: String): List<ProjectField> =
        client.query("projects/projectFields", buildJsonObject { put("projectId", projectId) },
            NodeData.serializer(ProjectFieldsNode.serializer())).node?.toModel()
            ?: throw GitHubApiException(GitHubApiError.NotFound("Project not found"))

    /** The project's saved views, in GitHub's order. */
    suspend fun views(projectId: String): List<ProjectView> =
        client.query("projects/projectViews", buildJsonObject { put("projectId", projectId) },
            NodeData.serializer(ProjectViewsNode.serializer())).node?.views?.nodes?.map { it.toModel() }
            ?: throw GitHubApiException(GitHubApiError.NotFound("Project not found"))

    /**
     * Every item that isn't archived (up to 1000), in the project's order, with its values in every field; with
     * [query], only the items matching it (the website's filter syntax, as in a view's filter).
     */
    suspend fun items(projectId: String, query: String? = null): List<ProjectItem> =
        fetchAll { after ->
            client.query("projects/projectItems", buildJsonObject {
                put("projectId", projectId)
                if (!query.isNullOrBlank()) put("query", query.trim())
                put("after", after)
            }, NodeData.serializer(ProjectItemsNode.serializer())).node?.items
                ?: throw GitHubApiException(GitHubApiError.NotFound("Project not found"))
        }.mapNotNull { it.toModel() }

    /** Puts the item after [afterId] in the project's order, or at the top when null. */
    suspend fun setPosition(projectId: String, itemId: String, afterId: String?) {
        client.query("projects/setItemPosition", buildJsonObject {
            put("projectId", projectId)
            put("itemId", itemId)
            if (afterId != null) put("afterId", afterId)
        }, SetPositionData.serializer())
    }

    /** Adds an issue or pull request (its node id [contentId]) to the project; GitHub returns the existing item if it is already there. */
    suspend fun addItem(projectId: String, contentId: String): ProjectItem =
        client.query("projects/addProjectItem", buildJsonObject {
            put("projectId", projectId)
            put("contentId", contentId)
        }, AddItemData.serializer()).addProjectV2ItemById?.item?.toModel() ?: throw itemMissing()

    /** Adds a draft issue, which lives only in the project. */
    suspend fun addDraft(projectId: String, title: String, body: String?): ProjectItem =
        client.query("projects/addProjectDraft", buildJsonObject {
            put("projectId", projectId)
            put("title", title)
            if (!body.isNullOrBlank()) put("body", body)
        }, AddDraftData.serializer()).addProjectV2DraftIssue?.projectItem?.toModel() ?: throw itemMissing()

    /** Hides the item from the project's views; it can be restored on GitHub. */
    suspend fun archiveItem(projectId: String, itemId: String) {
        client.query("projects/archiveProjectItem", buildJsonObject {
            put("projectId", projectId)
            put("itemId", itemId)
        }, ArchiveItemData.serializer())
    }

    /** Removes the item from the project (the issue or pull request itself stays; a draft is gone). */
    suspend fun deleteItem(projectId: String, itemId: String) {
        client.query("projects/deleteProjectItem", buildJsonObject {
            put("projectId", projectId)
            put("itemId", itemId)
        }, DeleteItemData.serializer())
    }

    /** Turns a draft into an issue of the repository [repositoryId] (a node id); the item stays, now with the issue. */
    suspend fun convertDraft(itemId: String, repositoryId: String): ProjectItem =
        client.query("projects/convertProjectDraft", buildJsonObject {
            put("itemId", itemId)
            put("repositoryId", repositoryId)
        }, ConvertDraftData.serializer()).convertProjectV2DraftIssueItemToIssue?.item?.toModel() ?: throw itemMissing()

    private fun itemMissing() = GitHubApiException(GitHubApiError.NotFound("Project item not returned"))

    /** Saves a view's [filter] and [visibleFieldIds], and its [layout] when given (left as it is when null). */
    suspend fun updateView(viewId: String, layout: ViewLayout?, filter: String, visibleFieldIds: List<String>) {
        client.query("projects/updateProjectView", buildJsonObject {
            put("viewId", viewId)
            if (layout != null) put("layout", "${layout.name}_LAYOUT")
            put("filter", filter)
            putJsonArray("visibleFieldIds") { visibleFieldIds.forEach { add(JsonPrimitive(it)) } }
        }, UpdateViewData.serializer())
    }

    /** Sets the item's value in the field, or clears the field when [value] is null. */
    suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?) {
        val variables = buildJsonObject {
            put("projectId", projectId)
            put("itemId", itemId)
            put("fieldId", fieldId)
            if (value != null) put("value", value.toInput())
        }
        if (value != null) client.query("projects/setItemValue", variables, SetItemValueData.serializer())
        else client.query("projects/clearItemField", variables, ClearItemFieldData.serializer())
    }
}
