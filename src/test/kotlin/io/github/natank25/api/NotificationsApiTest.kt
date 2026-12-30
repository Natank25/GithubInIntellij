package io.github.natank25.api

import io.github.natank25.api.model.NotificationSubject
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class NotificationsApiTest {
    private fun api(http: HttpExecutor, server: GitHubServer = GitHubServer.GITHUB_COM) =
        NotificationsApi(GitHubRestClient(server, token = { "test-token" }, http = http))

    @Test
    fun `the inbox with each thread's kind, number and page`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(200, mapOf("Last-Modified" to "Thu, 17 Dec 2026 09:30:00 GMT", "X-Poll-Interval" to "60"), fixture("notifications.json")) }
        val page = api(http).list(all = false, participating = true)
        val threads = page.threads!!
        assertEquals(listOf("101", "102", "103", "104"), threads.map { it.id })
        assertEquals(NotificationSubject.PULL_REQUEST, threads[0].subject)
        assertEquals(12, threads[0].number)
        assertEquals("https://github.com/octo/hello/pull/12", threads[0].webUrl)
        assertEquals("review_requested", threads[0].reason)
        assertEquals(Instant.parse("2026-12-17T09:30:00Z"), threads[0].updatedAt)
        assertEquals("https://github.com/octo/hello/issues/3", threads[1].webUrl)
        assertEquals(false, threads[1].unread)
        assertNull("never read", threads[0].lastReadAt)
        assertEquals(Instant.parse("2026-12-16T18:05:00Z"), threads[1].lastReadAt)
        assertNull("releases have no number", threads[2].number)
        assertEquals("https://github.com/octo/tools/releases", threads[2].webUrl)
        assertEquals("https://github.com/octo/tools/discussions", threads[3].webUrl)
        assertEquals("Thu, 17 Dec 2026 09:30:00 GMT", page.lastModified)
        assertEquals(60, page.pollInterval)

        val request = http.requests.single()
        assertEquals("GET", request.method)
        assertEquals("https://api.github.com/notifications?all=false&participating=true&per_page=50&page=1", request.url)
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals(GitHubRestClient.API_VERSION, request.headers["X-GitHub-Api-Version"])
        assertNull(request.rawBody)
    }

    @Test
    fun `an unchanged inbox answers 304 and no threads`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(304, mapOf("X-Poll-Interval" to "120"), "") }
        val page = api(http).list(all = true, participating = false, ifModifiedSince = "Thu, 17 Dec 2026 09:30:00 GMT")
        assertNull(page.threads)
        assertEquals("Thu, 17 Dec 2026 09:30:00 GMT", page.lastModified)
        assertEquals(120, page.pollInterval)
        assertEquals("Thu, 17 Dec 2026 09:30:00 GMT", http.requests.single().headers["If-Modified-Since"])
    }

    @Test
    fun `a next page is read, up to the limit`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(200, mapOf("Link" to "<https://api.github.com/notifications?page=2>; rel=\"next\""), fixture("notifications.json")) }
        api(http).list(all = true, participating = false)
        assertEquals(NotificationsApi.MAX_PAGES, http.requests.size)
        assertTrue(http.requests[1].url.endsWith("&page=2"))
        assertNull("only the first page asks for changes", http.requests[1].headers["If-Modified-Since"])
    }

    @Test
    fun `read, done, unsubscribe and all read use the REST methods`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(205, emptyMap(), "") }
        val api = api(http, GitHubServer("ghe.example.invalid", "https://ghe.example.invalid", "https://ghe.example.invalid/api/graphql"))
        api.markRead("101")
        api.markDone("101")
        api.unsubscribe("101")
        api.markAllRead(null, Instant.parse("2026-12-17T10:00:00Z"))
        api.markAllRead("octo/hello", Instant.parse("2026-12-17T10:00:00Z"))
        val base = "https://ghe.example.invalid/api/v3"
        assertEquals(
            listOf(
                "PATCH $base/notifications/threads/101",
                "DELETE $base/notifications/threads/101",
                "DELETE $base/notifications/threads/101/subscription",
                "PUT $base/notifications",
                "PUT $base/repos/octo/hello/notifications",
            ),
            http.requests.map { "${it.method} ${it.url}" },
        )
        assertEquals(Json.parseToJsonElement("""{"last_read_at":"2026-12-17T10:00:00Z","read":true}"""), http.requests[3].body)
    }

    @Test
    fun `a token without the notifications scope is told which scopes work`() = runBlocking {
        val http = FakeHttpExecutor {
            HttpResponse(403, mapOf("X-Accepted-OAuth-Scopes" to "notifications, repo", "X-OAuth-Scopes" to "read:org"), """{"message":"Forbidden"}""")
        }
        try {
            api(http).list(all = false, participating = false)
            fail("expected an error")
        } catch (e: GitHubApiException) {
            assertEquals(GitHubApiError.MissingScopes(listOf("notifications", "repo")), e.error)
        }
    }

    @Test
    fun `a fine-grained token's refusal keeps GitHub's message`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(403, emptyMap(), """{"message":"Resource not accessible by personal access token"}""") }
        try {
            api(http).list(all = false, participating = false)
            fail("expected an error")
        } catch (e: GitHubApiException) {
            assertEquals(GitHubApiError.Http(403, "Resource not accessible by personal access token"), e.error)
        }
    }

    @Test
    fun `REST roots for github com and Enterprise`() {
        assertEquals("https://api.github.com", GitHubServer.GITHUB_COM.restUrl)
        assertEquals("https://ghe.example.invalid/api/v3", GitHubServer("ghe.example.invalid", "", "https://ghe.example.invalid/api/graphql").restUrl)
    }
}
