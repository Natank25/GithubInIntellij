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

    private fun run(id: Long, branch: String, state: RunState, path: String = ".github/workflows/build.yml") = WorkflowRun(id, "Build", "Run $id",
        id.toInt(), 1, "push", state, branch, "sha$id", "https://github.com/octo/hello/actions/runs/$id", "mona", Instant.EPOCH, Instant.EPOCH,
        Instant.EPOCH, path = path)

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
        val fileReads: MutableList<String> = Collections.synchronizedList(mutableListOf())
        var files = mapOf(".github/workflows/build.yml" to "jobs:\n  test: {}\n  deploy: { needs: test }\n")
        var fileFailure: GitHubApiError? = null
        override suspend fun workflowFile(path: String, sha: String): String? {
            fileFailure?.let { throw GitHubApiException(it) }
            fileReads += "$path@$sha"
            return files[path]
        }
        var artifactFailure: GitHubApiError? = null
        override suspend fun artifacts(runId: Long): List<io.github.natank25.api.model.Artifact> {
            artifactFailure?.let { throw GitHubApiException(it) }
            return listOf(io.github.natank25.api.model.Artifact(runId * 100, "dist-$runId", 10, false, null))
        }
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
    fun `the selected run's workflow file is read at its commit, once`() {
        val source = FakeSource()
        val model = model(source)
        model.setAllBranches(true)
        model.waitFor { it.runs.size == 2 }
        model.select(2)
        val loaded = model.waitFor { it.workflowFile is WorkflowFileState.Loaded }.workflowFile as WorkflowFileState.Loaded
        assertEquals(listOf("test", "deploy"), loaded.jobs.map { it.id })
        model.select(1)
        model.waitFor { it.selectedRunId == 1L && it.workflowFile is WorkflowFileState.Loaded }
        model.select(2)
        model.waitFor { it.selectedRunId == 2L && it.workflowFile is WorkflowFileState.Loaded }
        assertEquals("each commit read once", listOf(".github/workflows/build.yml@sha2", ".github/workflows/build.yml@sha1"), source.fileReads.toList())
    }

    @Test
    fun `missing, unreadable and failed workflow files`() {
        val source = FakeSource()
        source.runs = listOf(
            run(1, "main", RunState.SUCCESS, path = "dynamic/dependabot/dependabot-updates"),
            run(2, "main", RunState.SUCCESS, path = ".github/workflows/gone.yml"),
            run(3, "main", RunState.SUCCESS, path = ".github/workflows/broken.yml"),
            run(4, "main", RunState.SUCCESS, path = ".github/workflows/build.yml"),
        )
        source.files = mapOf(".github/workflows/broken.yml" to "jobs: [", ".github/workflows/build.yml" to "jobs: {}")
        val model = model(source)
        model.setAllBranches(true)
        model.waitFor { it.runs.size == 4 }
        model.select(1)
        model.waitFor { it.workflowFile == WorkflowFileState.Missing }
        assertTrue("not a repository file: not read", source.fileReads.isEmpty())
        model.select(2)
        model.waitFor { it.selectedRunId == 2L && it.workflowFile == WorkflowFileState.Missing }
        model.select(3)
        model.waitFor { it.workflowFile == WorkflowFileState.Unreadable }
        source.fileFailure = GitHubApiError.Unauthorized
        model.select(4)
        assertEquals(WorkflowFileState.Failed(GitHubApiError.Unauthorized), model.waitFor { it.workflowFile is WorkflowFileState.Failed }.workflowFile)
        source.fileFailure = null
        model.select(3)
        model.select(4)
        model.waitFor { it.selectedRunId == 4L && it.workflowFile is WorkflowFileState.Loaded }
    }

    @Test
    fun `a run from elsewhere is added to the list and selected, and kept across reads until the branch changes`() {
        val source = FakeSource()
        val model = model(source)
        model.setBranch("main")
        model.waitFor { it.loaded && !it.loading }
        val old = run(9, "dark", RunState.FAILURE).copy(createdAt = Instant.EPOCH.minusSeconds(60))
        model.focus(old)
        val state = model.waitFor { it.selectedRunId == 9L && it.jobs != null }
        assertEquals("older, so last", listOf(2L, 9L), state.runs.map { it.id })
        model.refresh()
        model.waitFor { source.reads.size >= 2 && !it.loading }
        assertEquals(listOf(2L, 9L), model.state.value.runs.map { it.id })
        model.focus(run(2, "main", RunState.SUCCESS))
        assertEquals("already listed: only selected", 1, model.waitFor { it.selectedRunId == 2L }.pinned.size)
        model.setBranch("dark")
        assertTrue(model.waitFor { it.branch == "dark" }.pinned.isEmpty())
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

    @Test
    fun `the selected run's artifacts, and a failed read`() {
        val source = FakeSource()
        val model = model(source)
        model.setAllBranches(true)
        model.waitFor { it.runs.size == 2 }
        model.select(2)
        assertEquals(listOf("dist-2"), model.waitFor { it.artifacts != null }.artifacts!!.map { it.name })
        source.artifactFailure = GitHubApiError.Unauthorized
        model.select(1)
        val failed = model.waitFor { it.selectedRunId == 1L && it.artifactsError != null }
        assertEquals(GitHubApiError.Unauthorized, failed.artifactsError)
        assertEquals("not the previous run's", null, failed.artifacts)
    }
}
