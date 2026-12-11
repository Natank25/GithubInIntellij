package io.github.natank25.api

import io.github.natank25.api.model.Page
import io.github.natank25.api.model.PullRequest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pull request reads against one server. Stateless; caching lives in `PullRequestsRepository`. */
class PullRequestsApi(private val client: GitHubGraphQLClient) {

    /**
     * Runs a GitHub search for pull requests. [query] is GitHub search syntax and should contain `repo:` and
     * `is:pr`; issues in the results are dropped.
     */
    suspend fun searchPullRequests(query: String, first: Int = IssuesApi.DEFAULT_PAGE_SIZE, after: String? = null): Page<PullRequest> {
        val data = client.query("pullRequests/searchPullRequests", buildJsonObject {
            put("query", query)
            put("first", first)
            put("after", after)
        }, SearchData.serializer())
        val search = data.search
        // Search nodes are a union; anything that is not a PullRequest comes back as an empty object.
        val pullRequests = search.nodes
            .filter { it is JsonObject && "id" in it }
            .map { GitHubJson.decodeFromJsonElement(PullRequestDto.serializer(), it).toModel() }
        return Page(pullRequests, search.issueCount, search.pageInfo.hasNextPage, search.pageInfo.endCursor)
    }
}
