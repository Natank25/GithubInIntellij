package io.github.natank25.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Records requests and answers them with [respond]. */
class FakeHttpExecutor(private val respond: (Request) -> HttpResponse) : HttpExecutor {
    /** [rawBody] is null for requests without one (REST GET and DELETE). */
    class Request(val method: String, val url: String, val headers: Map<String, String>, val rawBody: String?) {
        val body: JsonObject get() = Json.parseToJsonElement(rawBody ?: error("no body")).jsonObject
        val query: String get() = (body["query"] as kotlinx.serialization.json.JsonPrimitive).content
        val variables: JsonObject get() = body["variables"]!!.jsonObject
    }

    val requests = mutableListOf<Request>()

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse =
        send("POST", url, headers, body)

    /** What [download] writes. */
    var downloadBytes: ByteArray = ByteArray(0)

    override suspend fun download(url: String, headers: Map<String, String>, target: java.nio.file.Path, progress: (Long, Long?) -> Unit) {
        requests += Request("DOWNLOAD", url, headers, null)
        java.nio.file.Files.write(target, downloadBytes)
        progress(downloadBytes.size.toLong(), downloadBytes.size.toLong())
    }

    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val request = Request(method, url, headers, body)
        requests += request
        return respond(request)
    }
}

fun fixture(name: String): String =
    FakeHttpExecutor::class.java.getResource("/fixtures/$name")?.readText() ?: error("Missing fixture $name")

fun ok(body: String) = HttpResponse(200, emptyMap(), body)

fun testClient(http: HttpExecutor) = GitHubGraphQLClient(GitHubServer.GITHUB_COM, token = { "test-token" }, http = http)
