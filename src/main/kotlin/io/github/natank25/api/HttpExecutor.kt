package io.github.natank25.api

import com.intellij.util.io.HttpRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection

class HttpResponse(val status: Int, val headers: Map<String, String>, val body: String) {
    /** Header lookup ignoring case, as HTTP header names are case-insensitive. */
    fun header(name: String): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** Sends HTTP requests. Tests replace it with a fake that returns recorded responses. */
fun interface HttpExecutor {
    suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpResponse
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
}
