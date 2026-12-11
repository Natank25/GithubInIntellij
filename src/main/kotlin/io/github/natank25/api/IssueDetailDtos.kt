package io.github.natank25.api

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.TimelineItem
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

@Serializable
internal data class CommentDto(
    val id: String,
    val url: String,
    val body: String,
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    @Serializable(InstantSerializer::class) val lastEditedAt: Instant? = null,
    val viewerCanUpdate: Boolean = false,
    val viewerCanDelete: Boolean = false,
    val author: ActorDto? = null,
) {
    fun toModel() = IssueComment(id, url, author?.toModel(), body, createdAt, lastEditedAt, viewerCanUpdate, viewerCanDelete)
}

/**
 * The issue node of `issueDetail.graphql`: [IssueDto]'s fields plus body and timeline. Kept as raw JSON so both
 * parts decode from the same object.
 */
@Serializable
internal data class IssueDetailRepo(val issue: JsonObject? = null)

@Serializable
internal data class IssueBodyDto(
    val body: String = "",
    @Serializable(InstantSerializer::class) val lastEditedAt: Instant? = null,
    val viewerCanUpdate: Boolean = false,
    val timelineItems: ConnectionDto<JsonObject> = ConnectionDto(),
)

@Serializable
private data class LabelEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val label: LabelDto,
)

@Serializable
private data class AssigneeEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    /** Empty object when the assignee is a type without login (should not happen, but the API allows it). */
    val assignee: JsonObject? = null,
)

@Serializable
private data class ClosedEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val stateReason: IssueStateReason? = null,
)

@Serializable
private data class SimpleEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
)

@Serializable
private data class RenamedEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val previousTitle: String,
    val currentTitle: String,
)

@Serializable
private data class MilestoneEventDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val milestoneTitle: String,
)

@Serializable
internal data class RepoNameDto(val nameWithOwner: String)

@Serializable
private data class ReferenceSourceDto(val number: Int, val title: String, val url: String, val repository: RepoNameDto)

@Serializable
private data class CrossReferenceDto(
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    val actor: ActorDto? = null,
    val willCloseTarget: Boolean = false,
    val source: JsonObject,
)

/** Decodes one `timelineItems` node by its `__typename`; null for types we do not show. */
internal fun parseTimelineItem(node: JsonObject): TimelineItem? {
    fun <T> decode(serializer: KSerializer<T>): T = GitHubJson.decodeFromJsonElement(serializer, node)
    fun JsonObject.actorOrNull(): Actor? =
        if ("login" in this) GitHubJson.decodeFromJsonElement(ActorDto.serializer(), this).toModel() else null

    return when (node.typename()) {
        "IssueComment" -> TimelineItem.Comment(decode(CommentDto.serializer()).toModel())
        "LabeledEvent", "UnlabeledEvent" -> decode(LabelEventDto.serializer()).let {
            TimelineItem.Labeled(it.actor?.toModel(), it.createdAt, it.label.toModel(), added = node.typename() == "LabeledEvent")
        }
        "AssignedEvent", "UnassignedEvent" -> decode(AssigneeEventDto.serializer()).let {
            TimelineItem.Assigned(it.actor?.toModel(), it.createdAt, it.assignee?.actorOrNull(), added = node.typename() == "AssignedEvent")
        }
        "ClosedEvent" -> decode(ClosedEventDto.serializer()).let { TimelineItem.Closed(it.actor?.toModel(), it.createdAt, it.stateReason) }
        "ReopenedEvent" -> decode(SimpleEventDto.serializer()).let { TimelineItem.Reopened(it.actor?.toModel(), it.createdAt) }
        "RenamedTitleEvent" -> decode(RenamedEventDto.serializer()).let {
            TimelineItem.Renamed(it.actor?.toModel(), it.createdAt, it.previousTitle, it.currentTitle)
        }
        "MilestonedEvent", "DemilestonedEvent" -> decode(MilestoneEventDto.serializer()).let {
            TimelineItem.Milestoned(it.actor?.toModel(), it.createdAt, it.milestoneTitle, added = node.typename() == "MilestonedEvent")
        }
        "CrossReferencedEvent" -> {
            val event = decode(CrossReferenceDto.serializer())
            val type = event.source.typename()
            // Sources we cannot read (e.g. in a private repository) come back without fields.
            if (type != "Issue" && type != "PullRequest" || "number" !in event.source) return null
            val source = GitHubJson.decodeFromJsonElement(ReferenceSourceDto.serializer(), event.source)
            TimelineItem.CrossReferenced(
                event.actor?.toModel(), event.createdAt,
                TimelineItem.Reference(source.repository.nameWithOwner, source.number, source.title, source.url, isPullRequest = type == "PullRequest"),
                event.willCloseTarget,
            )
        }
        else -> parsePullRequestEvent(node)
    }
}

internal fun JsonObject.typename(): String? = (this["__typename"] as? JsonPrimitive)?.contentOrNull

@Serializable
internal data class AddCommentData(val addComment: AddCommentPayload) {
    @Serializable
    data class AddCommentPayload(val commentEdge: Edge)

    @Serializable
    data class Edge(val node: CommentDto)
}

@Serializable
internal data class UpdateCommentData(val updateIssueComment: Payload) {
    @Serializable
    data class Payload(val issueComment: CommentDto)
}

@Serializable
internal data class DeleteCommentData(val deleteIssueComment: JsonObject? = null)
