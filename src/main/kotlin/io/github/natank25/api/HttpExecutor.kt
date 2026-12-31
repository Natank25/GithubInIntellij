package io.github.natank25.api

import com.intellij.util.io.HttpRequests
import com.intellij.util.net.JdkProxyProvider
import com.intellij.util.net.ssl.CertificateManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.time.Duration

class HttpResponse(val status: Int, val headers: Map<String, String>, val body: String) {
    /** Header lookup ignoring case, as HTTP header names are case-insensitive. */
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** Sends HTTP requests. Tests replace it with a fake that returns recorded responses. */
fun interface HttpExecutor {
    suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse

    /** Any method, with a JSON [body] or none: GitHub's REST API needs GET, PUT, PATCH and DELETE. */
    suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse =
        if (method == "POST" && body != null) postJson(url, headers, body) else throw IOException("HTTP $method is not supported")

    /**
     * GETs [url] into the file [target], calling [progress] with the bytes written so far and the total when known;
     * an answer of 400 or more is thrown as an [IOException].
     */
    suspend fun download(url: String, headers: Map<String, String>, target: Path, progress: (Long, Long?) -> Unit) {
        throw IOException("Downloads are not supported")
    }
}

/** Real executor on the platform's [HttpRequests], which applies the IDE's proxy and certificate settings. */
object PlatformHttpExecutor : HttpExecutor {
    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse =
        withContext(Dispatchers.IO) {
            HttpRequests.post(url, "application/json")
                .tuner { connection -> headers.forEach(connection::setRequestProperty) }
                .throwStatusCodeException(false)
                .connect { request ->
                    request.write(body)
                    val connection = request.connection as HttpURLConnection
                    val status = connection.responseCode
                    val text = if (status < 400) request.readString() else request.readError().orEmpty()
                    val responseHeaders = connection.headerFields
                        .filterKeys { it != null }
                        .mapValues { (_, values) -> values.joinToString(",") }
                    HttpResponse(status, responseHeaders, text)
                }
        }

    /**
     * The JDK's client, since [HttpRequests] can't send PATCH (it asks for it with `X-HTTP-Method-Override`, which
     * GitHub ignores); with the IDE's proxy and certificates.
     */
    private val client: HttpClient by lazy {
        val proxy = JdkProxyProvider.getInstance()
        HttpClient.newBuilder()
            .proxy(proxy.proxySelector)
            .authenticator(proxy.authenticator)
            .sslContext(CertificateManager.getInstance().sslContext)
            .connectTimeout(Duration.ofSeconds(30))
            // GitHubRestClient follows redirects, so a token never goes to another host.
            .followRedirects(HttpClient.Redirect.NEVER)
            .build()
    }

    override suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse {
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60)).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (body != null) header("Content-Type", "application/json")
            method(method, body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
        }.build()
        val response = try {
            client.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofString()).await()
        } catch (e: IOException) {
            throw e
        } catch (e: java.util.concurrent.CompletionException) {
            throw (e.cause as? IOException) ?: IOException(e.cause?.message ?: e.message, e)
        }
        return HttpResponse(response.statusCode(), response.headers().map().mapValues { (_, values) -> values.joinToString(",") }, response.body())
    }

    override suspend fun download(url: String, headers: Map<String, String>, target: Path, progress: (Long, Long?) -> Unit) {
        val request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(30)).apply {
            headers.forEach { (name, value) -> header(name, value) }
            GET()
        }.build()
        val response = try {
            client.sendAsync(request, java.net.http.HttpResponse.BodyHandlers.ofInputStream()).await()
        } catch (e: java.util.concurrent.CompletionException) {
            throw (e.cause as? IOException) ?: IOException(e.cause?.message ?: e.message, e)
        }
        withContext(Dispatchers.IO) {
            response.body().use { input ->
                if (response.statusCode() >= 400) throw IOException("HTTP ${response.statusCode()}")
                val total = response.headers().firstValueAsLong("content-length").takeIf { it.isPresent }?.asLong
                Files.newOutputStream(target, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    while (true) {
                        ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        progress(written, total)
                    }
                }
            }
        }
    }
}
