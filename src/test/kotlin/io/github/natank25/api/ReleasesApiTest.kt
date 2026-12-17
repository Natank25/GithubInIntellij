package io.github.natank25.api

import io.github.natank25.api.model.NewRelease
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ReleasesApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private fun api(http: HttpExecutor) = ReleasesApi(GitHubRestClient(GitHubServer.GITHUB_COM, token = { "test-token" }, http = http))

    @Test
    fun `releases, drafts included`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("releases.json")) }
        val releases = api(http).releases(repo)
        assertEquals("https://api.github.com/repos/octo/hello/releases?per_page=30", http.requests.single().url)
        assertEquals(listOf(3L, 2L, 1L), releases.map { it.id })
        val draft = releases[0]
        assertTrue(draft.draft)
        assertNull(draft.publishedAt)
        assertEquals("v1.3.0", draft.title)
        assertEquals("", draft.body)
        assertEquals("Spring", releases[1].title)
        assertEquals(Instant.parse("2026-04-01T11:00:00Z"), releases[1].publishedAt)
        assertNull(releases[2].author)
    }

    @Test
    fun `tags, generated notes, a new draft, publishing and deleting`() = runBlocking {
        val release = """{"id":4,"tag_name":"v1.3.0","name":"v1.3.0","body":"notes","draft":true,"created_at":"2026-12-17T10:00:00Z"}"""
        val http = FakeHttpExecutor { request ->
            when {
                request.url.contains("/tags") -> ok("""[{"name":"v1.2.0"},{"name":"v1.1.0"}]""")
                request.url.endsWith("/generate-notes") -> ok("""{"name":"v1.3.0","body":"## What's Changed\n* Fix by @mona in #14"}""")
                request.method == "DELETE" -> HttpResponse(204, emptyMap(), "")
                else -> ok(release)
            }
        }
        val api = api(http)
        assertEquals(listOf("v1.2.0", "v1.1.0"), api.tags(repo))
        val notes = api.generateNotes(repo, "v1.3.0", "main", "v1.2.0")
        assertEquals("v1.3.0", notes.name)
        assertTrue(notes.body.contains("#14"))
        assertEquals("""{"tag_name":"v1.3.0","target_commitish":"main","previous_tag_name":"v1.2.0"}""", http.requests.last().rawBody)
        api.generateNotes(repo, "v1.3.0", null, null)
        assertEquals("""{"tag_name":"v1.3.0"}""", http.requests.last().rawBody)

        val created = api.create(repo, NewRelease("v1.3.0", "main", "v1.3.0", "notes", draft = true, prerelease = false))
        assertEquals(4L, created.id)
        val create = http.requests.last()
        assertEquals("POST https://api.github.com/repos/octo/hello/releases", "${create.method} ${create.url}")
        assertEquals("""{"tag_name":"v1.3.0","target_commitish":"main","name":"v1.3.0","body":"notes","draft":true,"prerelease":false}""", create.rawBody)

        api.publish(repo, 4)
        val publish = http.requests.last()
        assertEquals("PATCH https://api.github.com/repos/octo/hello/releases/4", "${publish.method} ${publish.url}")
        assertEquals("""{"draft":false}""", publish.rawBody)
        api.delete(repo, 4)
        assertEquals("DELETE https://api.github.com/repos/octo/hello/releases/4", http.requests.last().let { "${it.method} ${it.url}" })
    }
}
