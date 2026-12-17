package io.github.natank25.actions

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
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
        _state.update { it.copy(branch = branch, runs = if (it.allBranches) it.runs else emptyList(), loaded = it.allBranches && it.loaded) }
        if (!_state.value.allBranches) refresh()
    }

    fun setAllBranches(all: Boolean) {
        if (all == _state.value.allBranches) return
        _state.update { it.copy(allBranches = all, runs = emptyList(), loaded = false) }
        refresh()
    }

    fun select(runId: Long?) {
        if (runId == _state.value.selectedRunId) return
        _state.update { it.copy(selectedRunId = runId, jobs = null, jobsError = null) }
        if (runId != null) scope.launch { readJobs(runId) }
    }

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
                else s.copy(runs = runs, loading = false, loaded = true, error = null)
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(loading = false) }
            throw e
        } catch (e: GitHubApiException) {
            _state.update { it.copy(loading = false, loaded = true, error = e.error) }
        }
        _state.value.selectedRunId?.let { readJobs(it) }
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
