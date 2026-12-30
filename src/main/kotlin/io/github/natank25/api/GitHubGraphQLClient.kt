package io.github.natank25.api

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.IOException
import java.time.Instant

/** JSON settings for GitHub responses: tolerate fields we do not model. */
val GitHubJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/**
 * Sends GraphQL documents to one [GitHubServer] and decodes the `data` field, turning every failure into a
 * [GitHubApiException]. [token] is asked for on every call, so a re-login takes effect immediately.
 */
class GitHubGraphQLClient(
    val server: GitHubServer,
    private val token: suspend () -> String,
    private val http: HttpExecutor = PlatformHttpExecutor,
    private val json: Json = GitHubJson,
) {
    /** Runs the document [queryName] (see [GraphQLQueries]) and decodes `data` with [deserializer]. */
    /**
     * With [partial], errors that come with data (an alias's issue deleted, a reference GitHub hides) leave those
     * parts null instead of failing the whole answer.
     */
    suspend fun <T> query(queryName: String, variables: JsonObject, deserializer: DeserializationStrategy<T>, partial: Boolean = false): T {
        val body = buildJsonObject {
            put("query", GraphQLQueries.load(queryName))
            put("variables", variables)
        }.toString()
        val headers = mapOf(
            "Authorization" to "Bearer ${token()}",
            "Accept" to "application/vnd.github+json",
            "User-Agent" to USER_AGENT,
        )
        val response = try {
            http.postJson(server.graphQLUrl, headers, body)
        } catch (e: IOException) {
            throw GitHubApiException(GitHubApiError.Network(e.message ?: e.javaClass.simpleName), e)
        }
        return decode(response, deserializer, partial)
    }

    private fun <T> decode(response: HttpResponse, deserializer: DeserializationStrategy<T>, partial: Boolean): T {
        HttpErrors.check(response, json)
        val root = try {
            json.parseToJsonElement(response.body).jsonObject
        } catch (e: SerializationException) {
            throw GitHubApiException(GitHubApiError.Network("Unreadable response from GitHub"), e)
        } catch (e: IllegalArgumentException) {
            throw GitHubApiException(GitHubApiError.Network("Unreadable response from GitHub"), e)
        }
        val data = root["data"]
        (root["errors"] as? JsonArray)?.takeIf { it.isNotEmpty() && !(partial && data is JsonObject) }?.let { throw GitHubApiException(graphQLError(it, response)) }
        if (data == null || data is JsonNull) throw GitHubApiException(GitHubApiError.GraphQL(listOf("Response has no data")))
        return try {
            json.decodeFromJsonElement(deserializer, data)
        } catch (e: SerializationException) {
            throw GitHubApiException(GitHubApiError.GraphQL(listOf("Unexpected response shape: ${e.message}")), e)
        } catch (e: IllegalArgumentException) {
            throw GitHubApiException(GitHubApiError.GraphQL(listOf("Unexpected response shape: ${e.message}")), e)
        }
    }

    private fun graphQLError(errors: JsonArray, response: HttpResponse): GitHubApiError {
        val objects = errors.mapNotNull { it as? JsonObject }
        val types = objects.mapNotNull { (it["type"] as? JsonPrimitive)?.contentOrNull }
        val messages = objects.mapNotNull { (it["message"] as? JsonPrimitive)?.contentOrNull }
        return when {
            "RATE_LIMITED" in types -> GitHubApiError.RateLimited(HttpErrors.resetAt(response))
            "NOT_FOUND" in types -> GitHubApiError.NotFound(messages.firstOrNull().orEmpty())
            "INSUFFICIENT_SCOPES" in types -> GitHubApiError.MissingScopes(requiredScopes(messages))
            else -> GitHubApiError.GraphQL(messages.ifEmpty { listOf("Unknown GraphQL error") })
        }
    }

    /** From "... requires one of the following scopes: ['read:project'], but your token has ...". */
    private fun requiredScopes(messages: List<String>): List<String> = messages
        .firstNotNullOfOrNull { REQUIRED_SCOPES.find(it) }
        ?.groupValues?.get(1)?.split(',')?.map { it.trim().trim('\'', '"') }?.filter { it.isNotEmpty() }
        .orEmpty()

    internal companion object {
        const val USER_AGENT = "GithubInJetbrains"
        val REQUIRED_SCOPES = Regex("""following scopes: \[([^\]]*)]""")
    }
}
