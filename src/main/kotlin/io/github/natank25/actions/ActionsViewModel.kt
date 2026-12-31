package io.github.natank25.actions

import io.github.natank25.actions.graphs.FileJob
import io.github.natank25.actions.graphs.WorkflowJobs
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Artifact
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** One repository's runs: [io.github.natank25.api.ActionsApi] in production, a fake in tests. */
interface ActionsSource {
    suspend fun runs(branch: String?): List<WorkflowRun>
    suspend fun jobs(runId: Long): List<WorkflowJob>
    suspend fun rerun(runId: Long, failedOnly: Boolean)
    suspend fun cancel(runId: Long)

    /** The text of the workflow file [path] at commit [sha]; null when it isn't there. */
    suspend fun workflowFile(path: String, sha: String): String?

    /** The artifacts run [runId] uploaded. */
    suspend fun artifacts(runId: Long): List<Artifact> = emptyList()
}

/** The selected run's workflow file, for the job graph's `needs`. */
sealed interface WorkflowFileState {
    data object None : WorkflowFileState
    data object Loading : WorkflowFileState
    data class Loaded(val jobs: List<FileJob>) : WorkflowFileState
    /** Not a file of the repository's `.github/workflows/`, or not found at the run's commit. */
    data object Missing : WorkflowFileState
    /** Not YAML, or without `jobs:`. */
    data object Unreadable : WorkflowFileState
    data class Failed(val error: GitHubApiError) : WorkflowFileState
}

data class ActionsState(
    val runs: List<WorkflowRun> = emptyList(),
    /** The checked-out branch's name on GitHub; null without one (detached, no repository). */
    val branch: String? = null,
    val allBranches: Boolean = false,
    val selectedRunId: Long? = null,
    /** The selected run's jobs; null while not loaded. */
    val jobs: List<WorkflowJob>? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: GitHubApiError? = null,
    val jobsError: GitHubApiError? = null,
    /** The selected run's artifacts; null while not loaded. */
    val artifacts: List<Artifact>? = null,
    val artifactsError: GitHubApiError? = null,
    val workflowFile: WorkflowFileState = WorkflowFileState.None,
    /** Runs shown at another's request (the trends) though the list's read doesn't have them. */
    val pinned: List<WorkflowRun> = emptyList(),
) {
    val selectedRun: WorkflowRun? get() = runs.firstOrNull { it.id == selectedRunId }

    /** Something shown may still change: read again soon. */
    val active: Boolean get() = runs.any { !it.state.finished } || jobs.orEmpty().any { !it.state.finished }

    /** The branch whose runs are shown; null: every branch. */
    val shownBranch: String? get() = if (allBranches) null else branch
}

enum class RunAction { RERUN, RERUN_FAILED, CANCEL }

data class RunActionFailure(val action: RunAction, val error: GitHubApiError)

/**
 * Workflow runs of the checked-out branch, or every branch, and the selected run's jobs. Reads them again every
 * [activeInterval] while something shown is unfinished, else every [idleInterval].
 */
class ActionsViewModel(
    private val scope: CoroutineScope,
    private val source: ActionsSource,
    private val activeInterval: Duration = 10.seconds,
    private val idleInterval: Duration = 1.minutes,
) {
    private val _state = MutableStateFlow(ActionsState())
    val state: StateFlow<ActionsState> = _state.asStateFlow()

    private val _failures = MutableSharedFlow<RunActionFailure>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val failures: SharedFlow<RunActionFailure> = _failures.asSharedFlow()

    private var pollJob: Job? = null

    /** Workflow files read, by path and commit: they never change. Failures aren't kept. */
    private val files = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, WorkflowFileState>()

    /** Reads now, then keeps reading; called again, reads again now. */
    fun refresh() {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (true) {
                read()
                delay(if (_state.value.active) activeInterval else idleInterval)
            }
        }
    }

    /** The checked-out branch changed (null: none). */
    fun setBranch(branch: String?) {
        if (branch == _state.value.branch) return
        _state.update { it.copy(branch = branch, runs = if (it.allBranches) it.runs else emptyList(), loaded = it.allBranches && it.loaded, pinned = emptyList()) }
        if (!_state.value.allBranches) refresh()
    }

    fun setAllBranches(all: Boolean) {
        if (all == _state.value.allBranches) return
        _state.update { it.copy(allBranches = all, runs = emptyList(), loaded = false, pinned = emptyList()) }
        refresh()
    }

    fun select(runId: Long?) {
        if (runId == _state.value.selectedRunId) return
        _state.update { it.copy(selectedRunId = runId, jobs = null, jobsError = null, workflowFile = WorkflowFileState.None, artifacts = null, artifactsError = null) }
        if (runId != null) {
            scope.launch { readJobs(runId) }
            scope.launch { readArtifacts(runId) }
            _state.value.selectedRun?.let { run -> scope.launch { readWorkflowFile(run) } }
        }
    }

    /** Selects [run], adding it to the list when the list doesn't have it (an older run, another branch). */
    fun focus(run: WorkflowRun) {
        _state.update { s ->
            if (s.runs.any { it.id == run.id }) s
            else s.copy(runs = withPinned(s.runs, s.pinned + run), pinned = s.pinned + run)
        }
        select(run.id)
    }

    private fun withPinned(runs: List<WorkflowRun>, pinned: List<WorkflowRun>): List<WorkflowRun> =
        (runs + pinned.filter { p -> runs.none { it.id == p.id } }).sortedByDescending { it.createdAt }

    fun rerun(runId: Long, failedOnly: Boolean) =
        act(if (failedOnly) RunAction.RERUN_FAILED else RunAction.RERUN) { source.rerun(runId, failedOnly) }

    fun cancel(runId: Long) = act(RunAction.CANCEL) { source.cancel(runId) }

    private fun act(action: RunAction, call: suspend () -> Unit) {
        scope.launch {
            try {
                call()
                refresh()
            } catch (e: GitHubApiException) {
                _failures.emit(RunActionFailure(action, e.error))
            }
        }
    }

    private suspend fun read() {
        val state = _state.value
        if (!state.allBranches && state.branch == null) {
            _state.update { it.copy(runs = emptyList(), loading = false, loaded = true, error = null) }
            return
        }
        val branch = state.shownBranch
        _state.update { it.copy(loading = true) }
        try {
            val runs = source.runs(branch)
            _state.update { s ->
                if (s.shownBranch != branch || s.allBranches != state.allBranches) s.copy(loading = false)
                else s.copy(runs = withPinned(runs, s.pinned), loading = false, loaded = true, error = null)
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: GitHubApiException) {
            _state.update { it.copy(loading = false, loaded = true, error = e.error) }
        }
        _state.value.selectedRunId?.let {
            readJobs(it)
            // A finished run's artifacts don't change, except by expiring.
            val s = _state.value
            if (s.artifacts == null || s.selectedRun?.state?.finished != true) readArtifacts(it)
        }
    }

    /** Artifacts can be uploaded until the run ends: read with its jobs. */
    private suspend fun readArtifacts(runId: Long) {
        try {
            val artifacts = source.artifacts(runId)
            _state.update { s -> if (s.selectedRunId == runId) s.copy(artifacts = artifacts, artifactsError = null) else s }
        } catch (e: GitHubApiException) {
            _state.update { s -> if (s.selectedRunId == runId) s.copy(artifactsError = e.error) else s }
        }
    }

    private suspend fun readWorkflowFile(run: WorkflowRun) {
        val path = WorkflowJobs.readablePath(run.path)
        val key = path?.let { it to run.sha }
        fun show(file: WorkflowFileState) = _state.update { s -> if (s.selectedRunId == run.id) s.copy(workflowFile = file) else s }
        if (key == null || run.sha.isEmpty()) return show(WorkflowFileState.Missing)
        files[key]?.let { return show(it) }
        show(WorkflowFileState.Loading)
        val file = try {
            val text = source.workflowFile(key.first, key.second)
            when (val jobs = text?.let(WorkflowJobs::parse)) {
                null -> if (text == null) WorkflowFileState.Missing else WorkflowFileState.Unreadable
                else -> WorkflowFileState.Loaded(jobs)
            }.also { files[key] = it }
        } catch (e: GitHubApiException) {
            WorkflowFileState.Failed(e.error)
        }
        show(file)
    }

    private suspend fun readJobs(runId: Long) {
        try {
            val jobs = source.jobs(runId)
            _state.update { s -> if (s.selectedRunId == runId) s.copy(jobs = jobs, jobsError = null) else s }
        } catch (e: GitHubApiException) {
            _state.update { s -> if (s.selectedRunId == runId) s.copy(jobsError = e.error) else s }
        }
    }
}
