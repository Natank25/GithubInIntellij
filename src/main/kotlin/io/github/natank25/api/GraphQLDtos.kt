package io.github.natank25.api

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant

// Wire shapes of GitHub's GraphQL responses. They mirror the .graphql documents and are mapped to the plain
// models in api/model before leaving the api package.

internal object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
}

@Serializable
internal data class PageInfoDto(val hasNextPage: Boolean, val endCursor: String? = null)

@Serializable
internal data class ConnectionDto<T>(
    val nodes: List<T> = emptyList(),
    val pageInfo: PageInfoDto? = null,
    val totalCount: Int? = null,
)

@Serializable
internal data class ActorDto(val login: String, val avatarUrl: String, val url: String, val id: String? = null) {
    fun toModel() = Actor(login, avatarUrl, url, id)
}

@Serializable
internal data class LabelDto(val id: String, val name: String, val color: String, val description: String? = null) {
    fun toModel() = Label(id, name, color, description)
}

@Serializable
internal data class MilestoneDto(
    val id: String,
    val number: Int,
    val title: String,
    @Serializable(InstantSerializer::class) val dueOn: Instant? = null,
) {
    fun toModel() = Milestone(id, number, title, dueOn)
}

@Serializable
internal data class CountDto(val totalCount: Int)

@Serializable
internal data class IssueDto(
    val id: String,
    val number: Int,
    val title: String,
    val state: IssueState,
    val stateReason: IssueStateReason? = null,
    val url: String,
    val author: ActorDto? = null,
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    @Serializable(InstantSerializer::class) val updatedAt: Instant,
    @Serializable(InstantSerializer::class) val closedAt: Instant? = null,
    val labels: ConnectionDto<LabelDto> = ConnectionDto(),
    val assignees: ConnectionDto<ActorDto> = ConnectionDto(),
    val milestone: MilestoneDto? = null,
    val comments: CountDto = CountDto(0),
) {
    fun toModel() = Issue(
        id = id,
        number = number,
        title = title,
        state = state,
        stateReason = stateReason,
        url = url,
        author = author?.toModel(),
        createdAt = createdAt,
        updatedAt = updatedAt,
        closedAt = closedAt,
        labels = labels.nodes.map { it.toModel() },
        assignees = assignees.nodes.map { it.toModel() },
        milestone = milestone?.toModel(),
        commentCount = comments.totalCount,
    )
}
