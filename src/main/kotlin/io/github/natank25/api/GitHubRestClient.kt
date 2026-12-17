package io.github.natank25.api

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder

/**
 * Calls GitHub's REST API on one [GitHubServer], for what GraphQL lacks (notifications). Failures become
 * [GitHubApiException]s as in [GitHubGraphQLClient]; 304 Not Modified is returned, not thrown.
 */
class GitHubRestClient(
    val server: GitHubServer,
    private val token: suspend () -> String,
    private val http: HttpExecutor = PlatformHttpExecutor,
    private val json: Json = GitHubJson,
) {
    /** Sends [method] to [path] (from the API's root, such as `/notifications`) with [query] parameters and a JSON [body]. */
    suspend fun call(
        method: String,
        path: String,
        query: Map<String, String> = emptyMap(),
        body: JsonObject? = null,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        val queryString = query.entries.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, Charsets.UTF_8)}" }
        val url = server.restUrl.trimEnd('/') + path + if (queryString.isEmpty()) "" else "?$queryString"
        val allHeaders = mapOf(
            "Authorization" to "Bearer ${token()}",
            "Accept" to "application/vnd.github+json",
            "X-GitHub-Api-Version" to API_VERSION,
            "User-Agent" to GitHubGraphQLClient.USER_AGENT,
        ) + headers
        var response = send(method, url, allHeaders, body?.toString())
        // Redirects are followed here: a log's is to another host, which must not get the token.
        var target = URI.create(url)
        repeat(MAX_REDIRECTS) {
            val location = response.header("location")?.takeIf { response.status in REDIRECTS } ?: return@repeat
            val next = target.resolve(location)
            val headers = if (next.host.equals(target.host, ignoreCase = true)) allHeaders else allHeaders - "Authorization"
            val keepMethod = response.status == 307 || response.status == 308
            response = send(if (keepMethod) method else "GET", next.toString(), headers, if (keepMethod) body?.toString() else null)
            target = next
        }
        if (response.status != NOT_MODIFIED) HttpErrors.check(response, json)
        return response
    }

    private suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse = try {
        http.send(method, url, headers, body)
    } catch (e: IOException) {
        throw GitHubApiException(GitHubApiError.Network(e.message ?: e.javaClass.simpleName), e)
    }

    /** The response's JSON body read with [deserializer]. */
    fun <T> decode(response: HttpResponse, deserializer: DeserializationStrategy<T>): T = try {
        json.decodeFromString(deserializer, response.body)
    } catch (e: SerializationException) {
        throw GitHubApiException(GitHubApiError.Network("Unreadable response from GitHub: ${e.message}"), e)
    } catch (e: IllegalArgumentException) {
        throw GitHubApiException(GitHubApiError.Network("Unreadable response from GitHub: ${e.message}"), e)
    }

    companion object {
        const val NOT_MODIFIED = 304
        private const val MAX_REDIRECTS = 3
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val API_VERSION = "2022-11-28"
    }
}
