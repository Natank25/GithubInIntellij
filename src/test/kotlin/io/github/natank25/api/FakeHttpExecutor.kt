package io.github.natank25.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Records requests and answers them with [respond]. */
class FakeHttpExecutor(private val respond: (Request) -> HttpResponse) : HttpExecutor {
    class Request(val url: String, val headers: Map<String, String>, val body: JsonObject) {
        val query: String get() = (body["query"] as kotlinx.serialization.json.JsonPrimitive).content
        val variables: JsonObject get() = body["variables"]!!.jsonObject
    }

    val requests = mutableListOf<Request>()

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse {
        val request = Request(url, headers, Json.parseToJsonElement(body).jsonObject)
        requests += request
        return respond(request)
    }
}

fun fixture(name: String): String =
    FakeHttpExecutor::class.java.getResource("/fixtures/$name")?.readText() ?: error("Missing fixture $name")

fun ok(body: String) = HttpResponse(200, emptyMap(), body)

fun testClient(http: HttpExecutor) = GitHubGraphQLClient(GitHubServer.GITHUB_COM, token = { "test-token" }, http = http)
