package io.github.natank25.actions

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Collections
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

class ActionsViewModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() = scope.cancel()

    private fun run(id: Long, branch: String, state: RunState) = WorkflowRun(id, "Build", "Run $id", id.toInt(), 1, "push", state, branch, "sha",
        "https://github.com/octo/hello/actions/runs/$id", "mona", Instant.EPOCH, Instant.EPOCH, Instant.EPOCH)

    private inner class FakeSource : ActionsSource {
        val reads: MutableList<String?> = Collections.synchronizedList(mutableListOf())
        val calls: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var runs = listOf(run(2, "main", RunState.SUCCESS), run(1, "dark", RunState.FAILURE))
        var fail: GitHubApiError? = null

        override suspend fun runs(branch: String?): List<WorkflowRun> {
            reads += branch
            return runs.filter { branch == null || it.branch == branch }
        }
        override suspend fun jobs(runId: Long) = listOf(WorkflowJob(runId * 10, "test", RunState.SUCCESS, null, null, "", emptyList()))
        override suspend fun rerun(runId: Long, failedOnly: Boolean) = call(if (failedOnly) "rerun failed $runId" else "rerun $runId")
        override suspend fun cancel(runId: Long) = call("cancel $runId")
        private fun call(what: String) {
            fail?.let { throw GitHubApiException(it) }
            calls += what
        }
    }

    private fun ActionsViewModel.waitFor(check: (ActionsState) -> Boolean): ActionsState =
        runBlocking { withTimeout(5_000) { state.first(check) } }

    private fun model(source: FakeSource, active: kotlin.time.Duration = 1.hours, idle: kotlin.time.Duration = 1.hours) =
        ActionsViewModel(scope, source, active, idle)

    @Test
    fun `the checked-out branch's runs, or every branch's`() {
        val source = FakeSource()
        val model = model(source)
        model.setBranch("main")
        assertEquals(listOf(2L), model.waitFor { it.loaded && !it.loading }.runs.map { it.id })
        model.setAllBranches(true)
        assertEquals(listOf(2L, 1L), model.waitFor { it.loaded && it.runs.size == 2 }.runs.map { it.id })
        assertEquals(null, source.reads.last())
    }

    @Test
    fun `no branch checked out reads nothing`() {
        val source = FakeSource()
        val model = model(source)
        model.refresh()
        val state = model.waitFor { it.loaded }
        assertTrue(state.runs.isEmpty())
        assertTrue(source.reads.isEmpty())
    }

    @Test
    fun `the selected run's jobs`() {
        val model = model(FakeSource())
        model.setAllBranches(true)
        model.waitFor { it.loaded && !it.loading }
        model.select(1)
        assertEquals(listOf(10L), model.waitFor { it.jobs != null }.jobs!!.map { it.id })
    }

    @Test
    fun `unfinished runs are read again soon, finished ones later`() = runBlocking {
        val source = FakeSource().apply { runs = listOf(run(3, "main", RunState.IN_PROGRESS)) }
        val model = model(source, active = 20.milliseconds)
        model.setBranch("main")
        withTimeout(5_000) { while (source.reads.size < 3) delay(10) }
        source.runs = listOf(run(3, "main", RunState.SUCCESS))
        model.waitFor { it.runs.singleOrNull()?.state == RunState.SUCCESS }
        delay(200)
        val after = source.reads.size
        delay(200)
        assertEquals("idle: no more reads", after, source.reads.size)
    }

    @Test
    fun `re-run and cancel are sent, then the runs are read again`() = runBlocking {
        val source = FakeSource()
        val model = model(source)
        model.setBranch("dark")
        model.waitFor { it.loaded && !it.loading }
        val readsBefore = source.reads.size
        model.rerun(1, failedOnly = true)
        model.cancel(1)
        withTimeout(5_000) { while (source.calls.size < 2 || source.reads.size < readsBefore + 1) delay(10) }
        assertEquals(setOf("rerun failed 1", "cancel 1"), source.calls.toSet())
    }

    @Test
    fun `a refused re-run is reported`(): Unit = runBlocking {
        val source = FakeSource().apply { fail = GitHubApiError.Http(403, "Must have admin rights") }
        val model = model(source)
        val failure = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { model.failures.first() } }
        model.rerun(1, failedOnly = false)
        assertEquals(RunActionFailure(RunAction.RERUN, GitHubApiError.Http(403, "Must have admin rights")), failure.await())
    }
}
