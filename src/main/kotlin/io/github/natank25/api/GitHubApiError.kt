package io.github.natank25.api

import java.time.Instant

/** Every way a GitHub API call can fail, so callers can show the right message or retry. */
sealed interface GitHubApiError {
    /** No token, or GitHub rejected it (HTTP 401). */
    data object Unauthorized : GitHubApiError

    /** Primary or secondary rate limit hit. [resetAt] is when requests are allowed again, if GitHub said. */
    data class RateLimited(val resetAt: Instant?) : GitHubApiError

    /** The repository or object does not exist, or the token cannot see it. */
    data class NotFound(val message: String) : GitHubApiError

    /** The token lacks a scope the request needs, such as `read:project`. [scopes]: any one of them is enough. */
    data class MissingScopes(val scopes: List<String>) : GitHubApiError

    /** GitHub answered with errors in the GraphQL response body. */
    data class GraphQL(val messages: List<String>) : GitHubApiError

    /** GitHub answered with an unexpected HTTP status. */
    data class Http(val status: Int, val message: String) : GitHubApiError

    /** The request did not reach GitHub, or the response could not be read. */
    data class Network(val message: String) : GitHubApiError
}

class GitHubApiException(val error: GitHubApiError, cause: Throwable? = null) :
    Exception(error.toString(), cause)
