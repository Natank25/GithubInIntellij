package io.github.natank25.actions.trends

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class TrendsTest {
    private fun at(minute: Long, second: Long = 0): Instant = Instant.parse("2026-12-30T10:00:00Z").plusSeconds(minute * 60 + second)

    private fun run(id: Long, state: RunState = RunState.SUCCESS, attempt: Int = 1, startMinute: Long = id * 10) = WorkflowRun(
        id, "Build", "Run $id", id.toInt(), attempt, "push", state, "main", "sha$id", "", null,
        at(startMinute), at(startMinute + 9), at(startMinute),
    )

    private fun job(id: Long, name: String, start: Instant, end: Instant?, attempt: Int = 1, state: RunState = RunState.SUCCESS, created: Instant? = start) =
        WorkflowJob(id, name, state, start, end, "", emptyList(), created, attempt)

    // TrendSeries

    @Test
    fun `totals run from the attempt's start to its last job's end, per job the slowest leg`() {
        val run = run(1)
        val jobs = listOf(
            job(1, "build", at(10, 5), at(12), created = at(10)),
            job(2, "test (ubuntu)", at(12, 10), at(15)),
            job(3, "test (windows)", at(12, 10), at(17)),
            job(4, "deploy", at(17, 5), at(17, 5), state = RunState.SKIPPED),
        )
        val series = TrendSeries.of(listOf(run), mapOf(1L to jobs))
        val point = series.points.single()
        assertEquals(Duration.ofMinutes(7), point.total)
        assertEquals(Duration.ofSeconds(115), point.perJob["build"])
        assertEquals("the slowest leg", Duration.ofSeconds(290), point.perJob["test"])
        assertFalse("skipped jobs don't count", "deploy" in point.perJob)
        assertEquals(Duration.ofSeconds(5), point.queued)
        assertEquals(listOf("test", "build"), series.jobKeys)
    }

    @Test
    fun `a re-run counts its latest attempt, and without jobs the run's own times`() {
        val rerun = run(2, attempt = 2, startMinute = 30)
        val jobs = listOf(job(1, "build", at(20), at(29)), job(2, "build", at(30), at(33), attempt = 2))
        val series = TrendSeries.of(listOf(rerun, run(1)), mapOf(2L to jobs))
        assertEquals("oldest first", listOf(1L, 2L), series.points.map { it.run.id })
        assertEquals(Duration.ofMinutes(9), series.points[0].total)
        assertNull(series.points[0].jobs)
        assertEquals(Duration.ofMinutes(3), series.points[1].total)
    }

    @Test
    fun `the median counts finished work only`() {
        val runs = listOf(run(1), run(2, RunState.FAILURE), run(3, RunState.CANCELLED), run(4))
        val jobs = mapOf(
            1L to listOf(job(1, "build", at(10), at(12))),
            2L to listOf(job(2, "build", at(20), at(24))),
            3L to listOf(job(3, "build", at(30), at(39))),
            4L to listOf(job(4, "build", at(40), at(50))),
        )
        val series = TrendSeries.of(runs, jobs)
        assertFalse(series.points[2].counted)
        assertEquals(Duration.ofMinutes(4), series.median)
        assertEquals(Duration.ofSeconds(150), TrendSeries.median(listOf(Duration.ofSeconds(100), Duration.ofSeconds(200))))
        assertNull(TrendSeries.median(emptyList()))
    }

    @Test
    fun `job names across runs`() {
        assertEquals("test", TrendSeries.jobKey("test (ubuntu, 17)"))
        assertEquals("Build", TrendSeries.jobKey("Build"))
        assertEquals("Deploy / upload", TrendSeries.jobKey("Deploy (prod) / upload"))
        assertEquals("Deploy / upload (a)", TrendSeries.jobKey("Deploy / upload (a)"))
    }

    // TrendsViewModel

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private inner class FakeSource : TrendsSource {
        var runs = listOf(run(1), run(2), run(3))
        val runReads: MutableList<Pair<String?, Int>> = Collections.synchronizedList(mutableListOf())
        val jobReads: MutableList<Long> = Collections.synchronizedList(mutableListOf())
        var failing = emptySet<Long>()
        val inFlight = AtomicInteger()
        var maxInFlight = 0
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun runs(branch: String?, count: Int): List<WorkflowRun> {
            runReads += branch to count
            return runs.take(count)
        }

        override suspend fun jobs(runId: Long): List<WorkflowJob> {
            val now = inFlight.incrementAndGet()
            synchronized(this) { maxInFlight = maxOf(maxInFlight, now) }
            try {
                gate?.await()
                jobReads += runId
                if (runId in failing) throw GitHubApiException(GitHubApiError.NotFound("Not Found"))
                return listOf(job(runId, "build", at(runId * 10), at(runId * 10 + 2)))
            } finally {
                inFlight.decrementAndGet()
            }
        }

        override suspend fun defaultBranch() = "main"
    }

    private fun TrendsViewModel.waitFor(check: (TrendsState) -> Boolean): TrendsState =
        runBlocking { withTimeout(5_000) { state.first(check) } }

    @Test
    fun `reads the default branch's runs, then their jobs, which are cached`() {
        val source = FakeSource()
        val cache = FinishedJobsCache()
        // One read at a time, so the order is the model's, not the threads'.
        val model = TrendsViewModel(scope, source, cache, "github.com/o/r", parallel = 1)
        model.refresh()
        val state = model.waitFor { it.loaded && !it.loading && it.pendingJobs == 0 }
        assertEquals(listOf<Pair<String?, Int>>("main" to 30), source.runReads.toList())
        assertEquals("newest first", listOf(3L, 2L, 1L), source.jobReads.toList())
        assertEquals(3, state.series.points.count { it.jobs != null })
        model.refresh()
        runBlocking { withTimeout(5_000) { while (source.runReads.size < 2) kotlinx.coroutines.delay(5) } }
        model.waitFor { !it.loading && it.pendingJobs == 0 }
        assertEquals("cached: not read again", 3, source.jobReads.size)
        val reran = source.runs.map { if (it.id == 2L) it.copy(attempt = 2) else it }
        source.runs = reran
        model.refresh()
        model.waitFor { it.runs.any { r -> r.attempt == 2 } && !it.loading && it.pendingJobs == 0 }
        assertEquals("a new attempt is read again", listOf(3L, 2L, 1L, 2L), source.jobReads.toList())
    }

    @Test
    fun `the branch and the count change what is read`() {
        val source = FakeSource()
        val model = TrendsViewModel(scope, source, FinishedJobsCache(), "k", TrendsSettings(BranchFilter.All, 2))
        model.refresh()
        assertEquals(2, model.waitFor { it.loaded && !it.loading }.runs.size)
        model.setBranch(BranchFilter.Named("dev"))
        model.waitFor { it.settings.branch is BranchFilter.Named && it.loaded && !it.loading }
        model.setCount(500)
        model.waitFor { it.settings.count == 100 && it.loaded && !it.loading }
        assertEquals(listOf<Pair<String?, Int>>(null to 2, "dev" to 2, "dev" to 100), source.runReads.toList())
    }

    @Test
    fun `at most four job reads at a time, and failed runs are counted apart`() {
        val source = FakeSource()
        source.runs = (1L..10L).map { run(it) }
        source.failing = setOf(4L)
        val gate = CompletableDeferred<Unit>()
        source.gate = gate
        val model = TrendsViewModel(scope, source, FinishedJobsCache(), "k")
        model.refresh()
        runBlocking { withTimeout(5_000) { while (source.inFlight.get() < 4) kotlinx.coroutines.delay(5) } }
        gate.complete(Unit)
        val state = model.waitFor { !it.loading && it.loaded && it.pendingJobs == 0 }
        assertEquals(4, source.maxInFlight)
        assertEquals(setOf(4L), state.failedRuns)
        assertEquals(9, state.jobs.size)
    }

    @Test
    fun `the cache forgets the oldest past its limit`() {
        val cache = FinishedJobsCache(limit = 2)
        cache.put("a", emptyList())
        cache.put("b", emptyList())
        cache.get("a")
        cache.put("c", emptyList())
        assertTrue(cache.get("a") != null)
        assertNull("b was used least recently", cache.get("b"))
        assertEquals(2, cache.size())
    }
}
