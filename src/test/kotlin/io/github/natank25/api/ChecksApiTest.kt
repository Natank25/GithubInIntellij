package io.github.natank25.api

import io.github.natank25.api.model.AnnotationLevel
import io.github.natank25.api.model.RunState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChecksApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private fun api(http: HttpExecutor) = ChecksApi(GitHubRestClient(GitHubServer.GITHUB_COM, token = { "test-token" }, http = http))

    @Test
    fun `check runs of a commit`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("checkRuns.json")) }
        val runs = api(http).checkRuns(repo, "abc123")
        assertEquals("https://api.github.com/repos/octo/hello/commits/abc123/check-runs?per_page=100", http.requests.single().url)
        assertEquals(listOf(77L, 78L, 79L), runs.map { it.id })
        assertEquals(listOf(RunState.FAILURE, RunState.IN_PROGRESS, RunState.SUCCESS), runs.map { it.state })
        assertEquals(listOf(3, 0, 1), runs.map { it.annotationsCount })
        assertEquals(listOf(true, true, false), runs.map { it.fromActions })
        assertEquals("https://github.com/octo/hello/runs/77", runs[0].url)
    }

    @Test
    fun `a check run's annotations`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("checkAnnotations.json")) }
        val annotations = api(http).annotations(repo, 77)
        assertEquals("https://api.github.com/repos/octo/hello/check-runs/77/annotations?per_page=100", http.requests.single().url)
        val (error, warning, actions) = annotations
        assertEquals("src/Main.kt", error.path)
        assertEquals(3 to 3, error.startLine to error.endLine)
        assertEquals(5 to 9, error.startColumn to error.endColumn)
        assertEquals(AnnotationLevel.FAILURE, error.level)
        assertEquals("Compilation error", error.title)
        assertEquals("Unresolved reference: fooo", error.message)
        assertNull(error.rawDetails)
        // Columns only count on one line; a blank title is none.
        assertEquals(6 to 7, warning.startLine to warning.endLine)
        assertNull(warning.startColumn)
        assertNull(warning.title)
        assertEquals(AnnotationLevel.WARNING, warning.level)
        assertEquals("detekt: UnusedVariable", warning.rawDetails)
        assertEquals(".github", actions.path)
        assertEquals(AnnotationLevel.FAILURE, actions.level)
        assertNull(actions.startColumn)
    }
}
