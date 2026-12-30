package io.github.natank25.actions.trends

import com.intellij.openapi.components.Service
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentLinkedQueue

/** One workflow's runs and their jobs: [io.github.natank25.api.ActionsApi] in production, a fake in tests. */
interface TrendsSource {
    /** The newest completed runs, of [branch] only when given. */
    suspend fun runs(branch: String?, count: Int): List<WorkflowRun>

    /** The run's jobs of every attempt. */
    suspend fun jobs(runId: Long): List<WorkflowJob>

    suspend fun defaultBranch(): String
}

/** Which runs the trend shows: the repository's default branch, one branch, or every branch. */
sealed interface BranchFilter {
    data object Default : BranchFilter
    data class Named(val name: String) : BranchFilter
    data object All : BranchFilter
}

data class TrendsSettings(val branch: BranchFilter = BranchFilter.Default, val count: Int = 30)

data class TrendsState(
    val settings: TrendsSettings = TrendsSettings(),
    /** The repository's default branch, once known. */
    val defaultBranch: String? = null,
    val runs: List<WorkflowRun> = emptyList(),
    /** Jobs loaded so far, by run id. */
    val jobs: Map<Long, List<WorkflowJob>> = emptyMap(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: GitHubApiError? = null,
    /** Runs whose jobs couldn't be read. */
    val failedRuns: Set<Long> = emptySet(),
) {
    val series: TrendSeries by lazy { TrendSeries.of(runs, jobs) }

    /** Runs still waiting for their jobs. */
    val pendingJobs: Int get() = runs.count { it.id !in jobs && it.id !in failedRuns }
}

/** Finished runs' jobs (they never change; a re-run is a new attempt), shared by every trends tab. */
class FinishedJobsCache(private val limit: Int = 1000) {
    private val map = object : LinkedHashMap<String, List<WorkflowJob>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<WorkflowJob>>?) = size > limit
    }

    @Synchronized
    fun get(key: String): List<WorkflowJob>? = map[key]

    @Synchronized
    fun put(key: String, jobs: List<WorkflowJob>) {
        map[key] = jobs
    }

    @Synchronized
    fun size() = map.size
}

@Service(Service.Level.APP)
class FinishedJobsService {
    val cache = FinishedJobsCache()
}

/**
 * The trend of one workflow: its last runs, then their jobs, the cached ones at once and the others at most
 * [parallel] at a time, newest first, so the chart fills in as they come. [cacheKey] names the repository in
 * the cache. No Swing.
 */
class TrendsViewModel(
    private val scope: CoroutineScope,
    private val source: TrendsSource,
    private val cache: FinishedJobsCache,
    private val cacheKey: String,
    settings: TrendsSettings = TrendsSettings(),
    private val parallel: Int = 4,
) {
    private val _state = MutableStateFlow(TrendsState(settings = settings))
    val state: StateFlow<TrendsState> = _state.asStateFlow()

    private var loadJob: Job? = null

    /** The newest load; an older, cancelled one doesn't end its loading state. */
    @Volatile
    private var generation = 0

    fun setBranch(branch: BranchFilter) = change { it.copy(branch = branch) }

    fun setCount(count: Int) = change { it.copy(count = count.coerceIn(1, 100)) }

    private fun change(update: (TrendsSettings) -> TrendsSettings) {
        val settings = update(_state.value.settings)
        if (settings == _state.value.settings) return
        _state.update { it.copy(settings = settings, runs = emptyList(), jobs = emptyMap(), failedRuns = emptySet(), loaded = false) }
        refresh()
    }

    /** Reads the runs again; jobs already read come from the cache. */
    fun refresh() {
        loadJob?.cancel()
        val current = ++generation
        loadJob = scope.launch { load(current) }
    }

    private suspend fun load(current: Int) {
        val settings = _state.value.settings
        _state.update { it.copy(loading = true, error = null) }
        try {
            val default = _state.value.defaultBranch
                ?: if (settings.branch == BranchFilter.Default) source.defaultBranch().also { b -> _state.update { it.copy(defaultBranch = b) } } else null
            val branch = when (val b = settings.branch) {
                BranchFilter.Default -> default
                is BranchFilter.Named -> b.name
                BranchFilter.All -> null
            }
            val runs = source.runs(branch, settings.count)
            val cached = runs.mapNotNull { run -> cache.get(key(run))?.let { run.id to it } }.toMap()
            _state.update { it.copy(runs = runs, jobs = cached, failedRuns = emptySet(), loaded = true) }
            // Workers take the runs from one queue, newest first, so reads start in that order.
            val queue = ConcurrentLinkedQueue(runs.filter { it.id !in cached }.sortedByDescending { it.createdAt })
            coroutineScope {
                repeat(parallel.coerceAtLeast(1)) {
                    launch {
                        while (true) {
                            val run = queue.poll() ?: break
                            try {
                                val jobs = source.jobs(run.id)
                                cache.put(key(run), jobs)
                                _state.update { s -> if (s.runs.any { it.id == run.id }) s.copy(jobs = s.jobs + (run.id to jobs)) else s }
                            } catch (e: GitHubApiException) {
                                _state.update { s -> s.copy(failedRuns = s.failedRuns + run.id) }
                            }
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GitHubApiException) {
            _state.update { it.copy(error = e.error, loaded = true) }
        } finally {
            if (current == generation) _state.update { it.copy(loading = false) }
        }
    }

    private fun key(run: WorkflowRun) = "$cacheKey|${run.id}|${run.attempt}"
}
