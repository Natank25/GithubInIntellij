package io.github.natank25.api

import io.github.natank25.api.model.CommitPullRequest
import io.github.natank25.api.model.PullRequestState
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Which pull request brought each commit in, [BATCH] commits per GraphQL request. */
class CommitPullRequestsApi(private val client: GitHubGraphQLClient) {
    /** What GitHub knows of a commit: its pull request, or none. */
    data class Found(val pullRequest: CommitPullRequest?)

    /**
     * The pull request of each of [oids] (full hashes), at most [BATCH]. A commit GitHub doesn't have (not pushed)
     * is missing from the map.
     */
    suspend fun pullRequests(repo: RepoCoordinates, oids: List<String>): Map<String, Found> {
        require(oids.size in 1..BATCH) { "1 to $BATCH commits, not ${oids.size}" }
        val variables = buildJsonObject {
            put("owner", repo.owner)
            put("name", repo.name)
            for (i in 0..<BATCH) put("o$i", oids.getOrElse(i) { oids[0] })
        }
        val repository = client.query("pullRequests/commitPullRequests", variables, RepositoryData.serializer(COMMIT_ALIASES))
            .repository ?: throw GitHubApiException(GitHubApiError.NotFound("Repository ${repo.fullName} not found"))
        return repository.values.filterNotNull().associate { it.oid to Found(pick(it.associatedPullRequests.nodes)) }
    }

    companion object {
        const val BATCH = 25

        /** The pull request that merged the commit (the first merged), else an open one, else the last closed one. */
        internal fun pick(nodes: List<CommitPullRequestDto>): CommitPullRequest? {
            val chosen = nodes.filter { it.state == "MERGED" }.minByOrNull { it.mergedAt.orEmpty() }
                ?: nodes.firstOrNull { it.state == "OPEN" }
                ?: nodes.lastOrNull()
                ?: return null
            return CommitPullRequest(chosen.number, chosen.title, runCatching { PullRequestState.valueOf(chosen.state) }.getOrNull())
        }
    }
}

@Serializable
internal data class CommitPullRequestDto(val number: Int, val title: String = "", val state: String = "", val mergedAt: String? = null)

@Serializable
internal data class CommitPullRequestNodesDto(val nodes: List<CommitPullRequestDto> = emptyList())

@Serializable
internal data class CommitWithPullRequestsDto(val oid: String, val associatedPullRequests: CommitPullRequestNodesDto = CommitPullRequestNodesDto())

/** `repository { c0: object(...) c1: ... }`: aliases to commits, null for unknown ones. */
private val COMMIT_ALIASES = MapSerializer(String.serializer(), CommitWithPullRequestsDto.serializer().nullable)
