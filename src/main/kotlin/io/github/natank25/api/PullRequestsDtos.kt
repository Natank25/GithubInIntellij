package io.github.natank25.api

import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import kotlinx.serialization.Serializable
import java.time.Instant

@Serializable
internal data class StatusRollupDto(val state: String? = null)

@Serializable
internal data class CommitChecksDto(val statusCheckRollup: StatusRollupDto? = null)

@Serializable
internal data class PullRequestCommitDto(val commit: CommitChecksDto)

@Serializable
internal data class PullRequestDto(
    val id: String,
    val number: Int,
    val title: String,
    val state: PullRequestState,
    val isDraft: Boolean = false,
    val url: String,
    @Serializable(InstantSerializer::class) val createdAt: Instant,
    @Serializable(InstantSerializer::class) val updatedAt: Instant,
    @Serializable(InstantSerializer::class) val closedAt: Instant? = null,
    @Serializable(InstantSerializer::class) val mergedAt: Instant? = null,
    val baseRefName: String,
    val headRefName: String,
    val isCrossRepository: Boolean = false,
    val headRepositoryOwner: LoginDto? = null,
    val author: ActorDto? = null,
    val labels: ConnectionDto<LabelDto> = ConnectionDto(),
    val assignees: ConnectionDto<ActorDto> = ConnectionDto(),
    val milestone: MilestoneDto? = null,
    val comments: CountDto = CountDto(0),
    /** A string, not the enum: GitHub may add values, and an unknown one must not fail the whole page. */
    val reviewDecision: String? = null,
    val commits: ConnectionDto<PullRequestCommitDto> = ConnectionDto(),
) {
    fun toModel() = PullRequest(
        id = id,
        number = number,
        title = title,
        state = state,
        isDraft = isDraft,
        url = url,
        author = author?.toModel(),
        createdAt = createdAt,
        updatedAt = updatedAt,
        closedAt = closedAt,
        mergedAt = mergedAt,
        baseRefName = baseRefName,
        headRefName = headRefName,
        headOwner = headRepositoryOwner?.login?.takeIf { isCrossRepository },
        labels = labels.nodes.map { it.toModel() },
        assignees = assignees.nodes.map { it.toModel() },
        milestone = milestone?.toModel(),
        commentCount = comments.totalCount,
        reviewDecision = ReviewDecision.entries.firstOrNull { it.name == reviewDecision },
        checks = ChecksState.fromStatusState(commits.nodes.lastOrNull()?.commit?.statusCheckRollup?.state),
    )
}
