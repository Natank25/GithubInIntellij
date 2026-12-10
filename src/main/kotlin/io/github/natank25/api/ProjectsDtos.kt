package io.github.natank25.api

import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.SingleSelectField
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable
internal data class ProjectSummaryDto(val id: String, val number: Int, val title: String, val url: String, val closed: Boolean = false) {
    fun toModel() = ProjectSummary(id, number, title, url)
}

@Serializable
internal data class ProjectsConnectionHolder(val projectsV2: ConnectionDto<ProjectSummaryDto>? = null)

@Serializable
internal data class RepositoryProjectsRepo(
    val projectsV2: ConnectionDto<ProjectSummaryDto> = ConnectionDto(),
    val owner: ProjectsConnectionHolder? = null,
)

@Serializable
internal data class NodeData<T>(val node: T? = null)

@Serializable
internal data class ProjectFieldsNode(val fields: ConnectionDto<JsonObject> = ConnectionDto())

@Serializable
internal data class ProjectOptionDto(val id: String, val name: String, val color: String = "GRAY", val description: String? = null) {
    fun toModel() = ProjectOption(id, name, OptionColor.entries.firstOrNull { it.name == color } ?: OptionColor.GRAY, description?.ifBlank { null })
}

@Serializable
internal data class SingleSelectFieldDto(val id: String, val name: String, val options: List<ProjectOptionDto> = emptyList()) {
    fun toModel() = SingleSelectField(id, name, options.map { it.toModel() })
}

@Serializable
internal data class ProjectItemsNode(val items: ConnectionDto<ProjectItemDto> = ConnectionDto())

@Serializable
internal data class NameWithOwnerDto(val nameWithOwner: String)

@Serializable
internal data class ProjectItemDto(
    val id: String,
    val isArchived: Boolean = false,
    val fieldValueByName: JsonObject? = null,
    val content: JsonObject? = null,
)

@Serializable
internal data class PullRequestContentDto(
    val number: Int,
    val title: String,
    val url: String,
    val state: PullRequestState,
    val isDraft: Boolean = false,
    val author: ActorDto? = null,
    val repository: NameWithOwnerDto,
)

@Serializable
internal data class IssueRepositoryDto(val repository: NameWithOwnerDto)

@Serializable
internal data class DraftContentDto(val title: String)

@Serializable
internal data class ProjectItemPayload(val projectV2Item: JsonObject? = null)

@Serializable
internal data class SetItemOptionData(val updateProjectV2ItemFieldValue: ProjectItemPayload? = null)

@Serializable
internal data class ClearItemFieldData(val clearProjectV2ItemFieldValue: ProjectItemPayload? = null)


/** The single-select fields among a project's fields (other field types come back as `{"__typename": ...}`). */
internal fun ProjectFieldsNode.singleSelectFields(): List<SingleSelectField> = fields.nodes
    .filter { it.typename() == "ProjectV2SingleSelectField" }
    .map { GitHubJson.decodeFromJsonElement<SingleSelectFieldDto>(it).toModel() }

/** Null for archived items and items the token can't see (redacted, empty content). */
internal fun ProjectItemDto.toModel(): ProjectItem? {
    if (isArchived) return null
    val content = content ?: return null
    val itemContent = when (content.typename()) {
        "Issue" -> ItemContent.IssueItem(
            GitHubJson.decodeFromJsonElement<IssueDto>(content).toModel(),
            GitHubJson.decodeFromJsonElement<IssueRepositoryDto>(content).repository.nameWithOwner,
        )
        "PullRequest" -> GitHubJson.decodeFromJsonElement<PullRequestContentDto>(content).let {
            ItemContent.PullRequestItem(it.number, it.title, it.url, it.state, it.isDraft, it.author?.toModel(), it.repository.nameWithOwner)
        }
        "DraftIssue" -> ItemContent.DraftItem(GitHubJson.decodeFromJsonElement<DraftContentDto>(content).title)
        else -> return null
    }
    val optionId = fieldValueByName?.takeIf { it.typename() == "ProjectV2ItemFieldSingleSelectValue" }
        ?.let { (it["optionId"] as? JsonPrimitive)?.contentOrNull }
    return ProjectItem(id, optionId, itemContent)
}
