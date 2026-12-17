package io.github.natank25.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant

/** HTTP statuses to [GitHubApiError], for the GraphQL and REST clients. */
internal object HttpErrors {
    /** Throws for any status outside 200..299. */
    fun check(response: HttpResponse, json: Json) {
        val status = response.status
        if (status in 200..299) return
        val error = when {
            status == 401 -> GitHubApiError.Unauthorized
            (status == 403 || status == 429) && isRateLimited(response) -> GitHubApiError.RateLimited(resetAt(response))
            status == 403 && missingScopes(response) != null -> GitHubApiError.MissingScopes(missingScopes(response)!!)
            status == 404 -> GitHubApiError.NotFound(messageOf(response, json))
            else -> GitHubApiError.Http(status, messageOf(response, json))
        }
        throw GitHubApiException(error)
    }

    /** A REST 403 names the scopes the endpoint accepts and the token's: those accepted, when the token has none. */
    private fun missingScopes(response: HttpResponse): List<String>? {
        val accepted = scopes(response.header("x-accepted-oauth-scopes")).ifEmpty { return null }
        return accepted.takeIf { scopes(response.header("x-oauth-scopes")).none { it in accepted } }
    }

    private fun scopes(header: String?): List<String> = header.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    private fun isRateLimited(response: HttpResponse): Boolean =
        response.header("x-ratelimit-remaining") == "0" ||
            response.header("retry-after") != null ||
            response.body.contains("rate limit", ignoreCase = true)

    fun resetAt(response: HttpResponse): Instant? {
        response.header("retry-after")?.toLongOrNull()?.let { return Instant.now().plusSeconds(it) }
        return response.header("x-ratelimit-reset")?.toLongOrNull()?.let(Instant::ofEpochSecond)
    }

    private fun messageOf(response: HttpResponse, json: Json): String {
        val parsed: JsonElement? = runCatching { json.parseToJsonElement(response.body) }.getOrNull()
        val message = (parsed as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull
        return message ?: "HTTP ${response.status}"
    }
}
