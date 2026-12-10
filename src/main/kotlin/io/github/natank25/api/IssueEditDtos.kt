package io.github.natank25.api

import io.github.natank25.api.model.IssueTemplate
import kotlinx.serialization.Serializable

@Serializable
internal data class RepositoryIdRepo(val id: String)

@Serializable
internal data class NameDto(val name: String)

@Serializable
internal data class LoginDto(val login: String)

@Serializable
internal data class IssueTemplateDto(
    val name: String,
    val about: String? = null,
    val title: String? = null,
    val body: String? = null,
    val labels: ConnectionDto<NameDto> = ConnectionDto(),
    val assignees: ConnectionDto<LoginDto> = ConnectionDto(),
) {
    fun toModel() = IssueTemplate(name, about, title, body, labels.nodes.map { it.name }, assignees.nodes.map { it.login })
}

@Serializable
internal data class IssueTemplatesRepo(val issueTemplates: List<IssueTemplateDto>? = null)

@Serializable
internal data class IssuePayload(val issue: IssueDto)

@Serializable
internal data class CreateIssueData(val createIssue: IssuePayload)

@Serializable
internal data class UpdateIssueData(val updateIssue: IssuePayload)

@Serializable
internal data class CloseIssueData(val closeIssue: IssuePayload)

@Serializable
internal data class ReopenIssueData(val reopenIssue: IssuePayload)

@Serializable
internal data class LinkedBranchData(val createLinkedBranch: kotlinx.serialization.json.JsonObject? = null)

@Serializable
internal data class IssueSummaryRepo(val issue: IssueDto? = null)
