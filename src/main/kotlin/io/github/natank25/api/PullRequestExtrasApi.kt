package io.github.natank25.api

import io.github.natank25.api.model.MergeQueueInfo
import io.github.natank25.api.model.PullRequestStack
import io.github.natank25.api.model.StackedPullRequest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Pull request features read apart from the pull request, since older GitHub Enterprise servers lack some of them:
 * the stack around it, the merge queue, and asking reviewers again.
 */
class PullRequestExtrasApi(private val client: GitHubGraphQLClient) {
    /**
     * The open pull requests of [repo] whose head is [base] (this one stacks on them) and whose base is [head] (they
     * stack on this one). Only pull requests whose head is in [repo] count, so a fork's same-named branch doesn't.
     */
    suspend fun stack(repo: RepoCoordinates, base: String, head: String): PullRequestStack {
        val data = client.query("pullRequests/pullRequestStack", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("base", base)
            put("head", head)
        }, RepositoryData.serializer(StackRepoDto.serializer())).repository ?: return PullRequestStack(emptyList(), emptyList())
        fun List<StackNodeDto>.ours() = filter { it.headRepository?.nameWithOwner.equals(repo.fullName, ignoreCase = true) }
            .map { StackedPullRequest(it.number, it.title, it.isDraft) }
        return PullRequestStack(data.below.nodes.ours(), data.above.nodes.ours())
    }

    suspend fun mergeQueue(repo: RepoCoordinates, number: Int): MergeQueueInfo {
        val pr = client.query("pullRequests/mergeQueue", buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            put("number", number)
        }, RepositoryData.serializer(MergeQueueRepoDto.serializer())).repository?.pullRequest
            ?: throw GitHubApiException(GitHubApiError.NotFound("Pull request #$number not found in ${repo.fullName}"))
        return MergeQueueInfo(pr.isMergeQueueEnabled, pr.isInMergeQueue, pr.mergeQueueEntry?.position, pr.mergeQueueEntry?.state)
    }

    /** Adds the pull request to its base branch's merge queue, if its head is still [expectedHeadOid]. */
    suspend fun enqueue(pullRequestId: String, expectedHeadOid: String?) {
        client.query("pullRequests/enqueuePullRequest", buildJsonObject {
            put("pullRequestId", pullRequestId)
            put("expectedHeadOid", expectedHeadOid)
        }, JsonObject.serializer())
    }

    suspend fun dequeue(pullRequestId: String) {
        client.query("pullRequests/dequeuePullRequest", buildJsonObject { put("id", pullRequestId) }, JsonObject.serializer())
    }

    /** Asks reviewers again, keeping the other requests (`union: true`). */
    suspend fun rerequestReviews(pullRequestId: String, userIds: List<String>, teamIds: List<String>) {
        client.query("pullRequests/rerequestReviews", buildJsonObject {
            put("pullRequestId", pullRequestId)
            putJsonArray("userIds") { userIds.forEach(::add) }
            putJsonArray("teamIds") { teamIds.forEach(::add) }
        }, JsonObject.serializer())
    }
}

@Serializable
internal data class StackHeadRepoDto(val nameWithOwner: String)

@Serializable
internal data class StackNodeDto(val number: Int, val title: String = "", val isDraft: Boolean = false, val headRepository: StackHeadRepoDto? = null)

@Serializable
internal data class StackNodesDto(val nodes: List<StackNodeDto> = emptyList())

@Serializable
internal data class StackRepoDto(val below: StackNodesDto = StackNodesDto(), val above: StackNodesDto = StackNodesDto())

@Serializable
internal data class MergeQueueEntryDto(val position: Int? = null, val state: String? = null)

@Serializable
internal data class MergeQueuePullRequestDto(
    val isMergeQueueEnabled: Boolean = false,
    val isInMergeQueue: Boolean = false,
    val mergeQueueEntry: MergeQueueEntryDto? = null,
)

@Serializable
internal data class MergeQueueRepoDto(val pullRequest: MergeQueuePullRequestDto? = null)
