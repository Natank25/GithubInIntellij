package io.github.natank25.actions.trends

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JobReliabilityTest {
    private fun at(minute: Long): Instant = Instant.parse("2026-12-30T10:00:00Z").plusSeconds(minute * 60)

    private fun run(id: Long, sha: String = "sha$id", attempt: Int = 1, state: RunState = RunState.SUCCESS) = WorkflowRun(
        id, "Build", "Run $id", id.toInt(), attempt, "push", state, "main", sha, "", null, at(id * 10), at(id * 10 + 5), at(id * 10),
    )

    private fun job(id: Long, name: String, state: RunState, attempt: Int = 1) =
        WorkflowJob(id, name, state, at(id), at(id + 1), "", emptyList(), at(id), attempt)

    private fun histories(runs: List<WorkflowRun>, jobs: Map<Long, List<WorkflowJob>>) =
        JobReliability.of(TrendSeries.of(runs, jobs)).associateBy { it.key }

    @Test
    fun `failure rate among finished runs, skipped and cancelled not counted`() {
        val runs = (1L..5L).map { run(it) }
        val jobs = mapOf(
            1L to listOf(job(1, "test", RunState.SUCCESS)),
            2L to listOf(job(2, "test", RunState.FAILURE)),
            3L to listOf(job(3, "test", RunState.CANCELLED)),
            4L to listOf(job(4, "test", RunState.SKIPPED)),
            5L to listOf(job(5, "test", RunState.SUCCESS)),
        )
        val test = histories(runs, jobs).getValue("test")
        assertEquals(1.0 / 3, test.failureRate!!, 1e-9)
        assertEquals(listOf(RunState.SUCCESS, RunState.FAILURE, RunState.CANCELLED, RunState.SKIPPED, RunState.SUCCESS), test.results.map { it.state })
        assertFalse("each run its own commit, no retries", test.flaky)
    }

    @Test
    fun `failed then passed on a retry of the same run is flaky`() {
        val runs = listOf(run(1, attempt = 2))
        val jobs = mapOf(1L to listOf(job(1, "test", RunState.FAILURE, attempt = 1), job(2, "test", RunState.SUCCESS, attempt = 2)))
        val test = histories(runs, jobs).getValue("test")
        val result = test.results.single()
        assertTrue(result.passedOnRetry)
        assertEquals(RunState.SUCCESS, result.state)
        assertEquals(setOf(1L), test.flakyRuns)
        assertEquals("its result is the latest attempt's", 0.0, test.failureRate!!, 0.0)
    }

    @Test
    fun `failed and passed in two runs of the same commit is flaky, a branch that broke isn't`() {
        val runs = listOf(run(1, sha = "a"), run(2, sha = "a"), run(3, sha = "b"), run(4, sha = "c"))
        val jobs = mapOf(
            1L to listOf(job(1, "test", RunState.FAILURE)),
            2L to listOf(job(2, "test", RunState.SUCCESS)),
            3L to listOf(job(3, "test", RunState.FAILURE)),
            4L to listOf(job(4, "test", RunState.FAILURE)),
        )
        val test = histories(runs, jobs).getValue("test")
        assertEquals(setOf(1L, 2L), test.flakyRuns)
    }

    @Test
    fun `matrix legs are one job, the worst leg, and jobs missing from a run or not loaded have no result`() {
        val runs = listOf(run(1), run(2), run(3))
        val jobs = mapOf(
            1L to listOf(job(1, "test (a)", RunState.SUCCESS), job(2, "test (b)", RunState.FAILURE), job(3, "lint", RunState.SUCCESS)),
            2L to listOf(job(4, "test (a)", RunState.SUCCESS)),
        )
        val all = histories(runs, jobs)
        val test = all.getValue("test")
        assertEquals(listOf(RunState.FAILURE, RunState.SUCCESS, null), test.results.map { it.state })
        assertFalse(test.results[2].loaded)
        val lint = all.getValue("lint")
        assertNull("not in run 2", lint.results[1].state)
        assertTrue(lint.results[1].loaded)
    }

    @Test
    fun `jobs that never ran are listed after the others`() {
        val runs = listOf(run(1))
        val jobs = mapOf(1L to listOf(job(1, "build", RunState.SUCCESS), job(2, "deploy", RunState.SKIPPED)))
        val keys = JobReliability.of(TrendSeries.of(runs, jobs)).map { it.key }
        assertEquals(listOf("build", "deploy"), keys)
        assertNull(histories(runs, jobs).getValue("deploy").failureRate)
    }
}
