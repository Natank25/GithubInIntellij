package io.github.natank25.api

import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectIteration
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewSort
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.api.model.PullRequestState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.LocalDate
import java.time.format.DateTimeParseException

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
internal data class ProjectIterationDto(val id: String, val title: String, val startDate: String, val duration: Int = 0) {
    fun toModel(): ProjectIteration? = parseDate(startDate)?.let { ProjectIteration(id, title, it, duration) }
}

@Serializable
internal data class IterationConfigurationDto(
    val iterations: List<ProjectIterationDto> = emptyList(),
    val completedIterations: List<ProjectIterationDto> = emptyList(),
)

@Serializable
internal data class ProjectFieldDto(
    val id: String? = null,
    val name: String? = null,
    val dataType: String? = null,
    val options: List<ProjectOptionDto>? = null,
    val multiSelectOptions: List<ProjectOptionDto>? = null,
    val configuration: IterationConfigurationDto? = null,
)

@Serializable
internal data class FieldIdDto(val id: String? = null)

@Serializable
internal data class ViewConfigurationDto(val visibleFields: ConnectionDto<FieldIdDto> = ConnectionDto())

@Serializable
internal data class SortByDto(val direction: String? = null, val field: FieldIdDto? = null)

@Serializable
internal data class ProjectViewDto(
    val id: String,
    val number: Int = 0,
    val name: String = "",
    val layout: String? = null,
    val filter: String? = null,
    val configuration: ViewConfigurationDto? = null,
    val groupByFields: ConnectionDto<FieldIdDto>? = null,
    val verticalGroupByFields: ConnectionDto<FieldIdDto>? = null,
    val sortByFields: ConnectionDto<SortByDto>? = null,
) {
    fun toModel() = ProjectView(
        id, number, name,
        when (layout) {
            "BOARD_LAYOUT" -> ViewLayout.BOARD
            "TABLE_LAYOUT" -> ViewLayout.TABLE
            "ROADMAP_LAYOUT" -> ViewLayout.ROADMAP
            else -> ViewLayout.UNKNOWN
        },
        configuration?.visibleFields?.nodes.orEmpty().mapNotNull { it.id },
        filter.orEmpty(),
        groupByFields?.nodes.orEmpty().mapNotNull { it.id },
        verticalGroupByFields?.nodes.orEmpty().mapNotNull { it.id },
        sortByFields?.nodes.orEmpty().mapNotNull { sort -> sort.field?.id?.let { ViewSort(it, sort.direction == "DESC") } },
    )
}

@Serializable
internal data class ProjectViewsNode(val views: ConnectionDto<ProjectViewDto> = ConnectionDto())

@Serializable
internal data class ProjectItemsNode(val items: ConnectionDto<ProjectItemDto> = ConnectionDto())

@Serializable
internal data class NameWithOwnerDto(val nameWithOwner: String)

@Serializable
internal data class ProjectItemDto(
    val id: String,
    val isArchived: Boolean = false,
    val fieldValues: ConnectionDto<JsonObject> = ConnectionDto(),
    val content: JsonObject? = null,
)

@Serializable
internal data class PullRequestContentDto(
    val id: String = "",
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
internal data class SetPositionData(val updateProjectV2ItemPosition: JsonObject? = null)

@Serializable
internal data class AddItemData(val addProjectV2ItemById: ItemPayload? = null)

@Serializable
internal data class AddDraftData(val addProjectV2DraftIssue: DraftPayload? = null)

@Serializable
internal data class ConvertDraftData(val convertProjectV2DraftIssueItemToIssue: ItemPayload? = null)

@Serializable
internal data class ItemPayload(val item: ProjectItemDto? = null)

@Serializable
internal data class DraftPayload(val projectItem: ProjectItemDto? = null)

@Serializable
internal data class ArchiveItemData(val archiveProjectV2Item: JsonObject? = null)

@Serializable
internal data class DeleteItemData(val deleteProjectV2Item: JsonObject? = null)

@Serializable
internal data class UpdateViewData(val updateProjectV2View: JsonObject? = null)

@Serializable
internal data class SetItemValueData(val updateProjectV2ItemFieldValue: ProjectItemPayload? = null)

@Serializable
internal data class ClearItemFieldData(val clearProjectV2ItemFieldValue: ProjectItemPayload? = null)

/** A GitHub `Date` ("2026-12-17"); null when missing or not a date. */
internal fun parseDate(text: String?): LocalDate? = try {
    text?.let(LocalDate::parse)
} catch (_: DateTimeParseException) {
    null
}

/**
 * The project's fields in its order. Text, number and date fields are `ProjectV2Field`s told apart by `dataType`;
 * the other `ProjectV2Field`s are GitHub's own (title, assignees, ...). Unknown field kinds are skipped.
 */
internal fun ProjectFieldsNode.toModel(): List<ProjectField> = fields.nodes.mapNotNull { node ->
    val dto = GitHubJson.decodeFromJsonElement<ProjectFieldDto>(node)
    val id = dto.id ?: return@mapNotNull null
    val name = dto.name.orEmpty()
    when (node.typename()) {
        "ProjectV2SingleSelectField" -> ProjectField.SingleSelect(id, name, dto.options.orEmpty().map { it.toModel() })
        "ProjectV2MultiSelectField" -> ProjectField.MultiSelect(id, name, dto.multiSelectOptions.orEmpty().map { it.toModel() })
        "ProjectV2IterationField" -> ProjectField.Iteration(
            id, name,
            dto.configuration?.iterations.orEmpty().mapNotNull { it.toModel() },
            dto.configuration?.completedIterations.orEmpty().mapNotNull { it.toModel() },
        )
        "ProjectV2Field" -> when (dto.dataType) {
            "TEXT" -> ProjectField.Text(id, name)
            "NUMBER" -> ProjectField.Number(id, name)
            "DATE" -> ProjectField.Date(id, name)
            else -> ProjectField.BuiltIn(id, name, dto.dataType.orEmpty())
        }
        else -> null
    }
}

/** One of `fieldValues`' nodes, by field id; null for GitHub's own fields' values and anything unreadable. */
internal fun parseFieldValue(node: JsonObject): Pair<String, FieldValue>? {
    val fieldId = ((node["field"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return null
    fun string(key: String) = (node[key] as? JsonPrimitive)?.contentOrNull
    val value = when (node.typename()) {
        "ProjectV2ItemFieldTextValue" -> string("text")?.let { FieldValue.Text(it) }
        "ProjectV2ItemFieldNumberValue" -> (node["number"] as? JsonPrimitive)?.doubleOrNull?.let { FieldValue.Number(it) }
        "ProjectV2ItemFieldDateValue" -> parseDate(string("date"))?.let { FieldValue.Date(it) }
        "ProjectV2ItemFieldSingleSelectValue" -> string("optionId")?.let { FieldValue.SingleSelect(it) }
        "ProjectV2ItemFieldMultiSelectValue" -> (node["options"] as? JsonArray)
            ?.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }
            ?.let { FieldValue.MultiSelect(it) }
        "ProjectV2ItemFieldIterationValue" -> {
            val iterationId = string("iterationId")
            val start = parseDate(string("startDate"))
            if (iterationId == null || start == null) null
            else FieldValue.Iteration(iterationId, string("title").orEmpty(), start, (node["duration"] as? JsonPrimitive)?.intOrNull ?: 0)
        }
        else -> null
    }
    return value?.let { fieldId to it }
}

/** [value] as GitHub's `ProjectV2FieldValue` input. */
internal fun FieldValue.toInput(): JsonElement = buildJsonObject {
    when (val value = this@toInput) {
        is FieldValue.Text -> put("text", value.text)
        is FieldValue.Number -> put("number", value.number)
        is FieldValue.Date -> put("date", value.date.toString())
        is FieldValue.SingleSelect -> put("singleSelectOptionId", value.optionId)
        is FieldValue.MultiSelect -> putJsonArray("multiSelectOptionIds") { value.optionIds.forEach { add(JsonPrimitive(it)) } }
        is FieldValue.Iteration -> put("iterationId", value.iterationId)
    }
}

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
            ItemContent.PullRequestItem(it.number, it.title, it.url, it.state, it.isDraft, it.author?.toModel(), it.repository.nameWithOwner, it.id)
        }
        "DraftIssue" -> ItemContent.DraftItem(GitHubJson.decodeFromJsonElement<DraftContentDto>(content).title)
        else -> return null
    }
    return ProjectItem(id, itemContent, fieldValues.nodes.mapNotNull(::parseFieldValue).toMap())
}
