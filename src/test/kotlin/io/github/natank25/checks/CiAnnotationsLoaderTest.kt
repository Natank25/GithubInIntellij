package io.github.natank25.checks

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.AnnotationLevel
import io.github.natank25.api.model.CheckAnnotation
import io.github.natank25.api.model.CheckRun
import io.github.natank25.api.model.RunState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CiAnnotationsLoaderTest {
    private fun run(id: Long, state: RunState, count: Int) = CheckRun(id, "check $id", state, "https://github.com/runs/$id", count, true)
    private fun annotation(path: String, line: Int) = CheckAnnotation(path, line, line, null, null, AnnotationLevel.FAILURE, null, "broken", null)

    private class FakeSource(val runs: Map<String, () -> List<CheckRun>>, val annotations: Map<Long, List<CheckAnnotation>>) : ChecksSource {
        val annotationReads = mutableListOf<Long>()
        override suspend fun checkRuns(sha: String) = runs[sha]?.invoke() ?: throw GitHubApiException(GitHubApiError.Http(422, "No commit found for SHA: $sha"))
        override suspend fun annotations(checkRunId: Long): List<CheckAnnotation> {
            annotationReads += checkRunId
            return annotations.getValue(checkRunId)
        }
    }

    @Test
    fun `annotations of the finished check runs of the checked-out commit`() = runBlocking {
        val source = FakeSource(
            mapOf("head" to { listOf(run(1, RunState.FAILURE, 2), run(2, RunState.IN_PROGRESS, 1), run(3, RunState.SUCCESS, 0)) }),
            mapOf(1L to listOf(annotation("a.kt", 3), annotation("b.kt", 1))),
        )
        val checks = CiAnnotationsLoader(source).load(listOf("head", "upstream"))!!
        assertEquals("head", checks.sha)
        assertTrue(checks.pending)
        assertEquals(listOf(1L), source.annotationReads)
        assertEquals(setOf("a.kt", "b.kt"), checks.byPath.keys)
        assertEquals(1L, checks.byPath.getValue("a.kt").single().run.id)
    }

    @Test
    fun `the upstream's checks when GitHub doesn't have the checked-out commit or it has no checks`() = runBlocking {
        val runs = mapOf("upstream" to { listOf(run(1, RunState.FAILURE, 1)) })
        val source = FakeSource(runs, mapOf(1L to listOf(annotation("a.kt", 3))))
        assertEquals("upstream", CiAnnotationsLoader(source).load(listOf("unpushed", "upstream"))!!.sha)
        val noChecks = FakeSource(runs + ("head" to { emptyList() }), mapOf(1L to listOf(annotation("a.kt", 3))))
        val checks = CiAnnotationsLoader(noChecks).load(listOf("head", "upstream"))!!
        assertEquals("upstream", checks.sha)
        assertFalse(checks.pending)
        assertNull(CiAnnotationsLoader(source).load(listOf("unpushed")))
    }

    @Test
    fun `a finished check run's annotations are read once`() = runBlocking {
        val source = FakeSource(mapOf("head" to { listOf(run(1, RunState.FAILURE, 1)) }), mapOf(1L to listOf(annotation("a.kt", 3))))
        val loader = CiAnnotationsLoader(source)
        loader.load(listOf("head"))
        loader.load(listOf("head"))
        assertEquals(listOf(1L), source.annotationReads)
    }

    @Test(expected = GitHubApiException::class)
    fun `other failures are thrown`(): Unit = runBlocking {
        val source = FakeSource(mapOf("head" to { throw GitHubApiException(GitHubApiError.Unauthorized) }), emptyMap())
        CiAnnotationsLoader(source).load(listOf("head", "upstream"))
    }
}
