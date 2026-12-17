package io.github.natank25.releases

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Release
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One repository's releases: [io.github.natank25.api.ReleasesApi] in production, a fake in tests. */
interface ReleasesSource {
    suspend fun releases(): List<Release>
    suspend fun publish(releaseId: Long)
    suspend fun delete(releaseId: Long)
}

data class ReleasesState(
    val releases: List<Release> = emptyList(),
    val selectedId: Long? = null,
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: GitHubApiError? = null,
) {
    val selected: Release? get() = releases.firstOrNull { it.id == selectedId }
}

enum class ReleaseAction { PUBLISH, DELETE }

data class ReleaseActionFailure(val action: ReleaseAction, val error: GitHubApiError)

/** The releases list and the selected release; publishing and deleting drafts. No Swing. */
class ReleasesViewModel(private val scope: CoroutineScope, private val source: ReleasesSource) {
    private val _state = MutableStateFlow(ReleasesState())
    val state: StateFlow<ReleasesState> = _state.asStateFlow()

    private val _failures = MutableSharedFlow<ReleaseActionFailure>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val failures: SharedFlow<ReleaseActionFailure> = _failures.asSharedFlow()

    private var job: Job? = null

    fun refresh() = read(quiet = false)

    /** Reads again without the loading state (live refresh); skipped while a read runs. */
    fun refreshQuietly() {
        if (job?.isActive == true) return
        read(quiet = true)
    }

    fun select(releaseId: Long?) {
        _state.update { it.copy(selectedId = releaseId) }
    }

    /** A release made in the IDE: read again and select it. */
    fun created(release: Release) {
        _state.update { it.copy(releases = listOf(release) + it.releases.filter { r -> r.id != release.id }, selectedId = release.id) }
        refresh()
    }

    fun publish(releaseId: Long) = act(ReleaseAction.PUBLISH) { source.publish(releaseId) }

    fun delete(releaseId: Long) = act(ReleaseAction.DELETE) {
        source.delete(releaseId)
        _state.update { s -> s.copy(releases = s.releases.filter { it.id != releaseId }, selectedId = s.selectedId.takeIf { it != releaseId }) }
    }

    private fun act(action: ReleaseAction, call: suspend () -> Unit) {
        scope.launch {
            try {
                call()
                refresh()
            } catch (e: GitHubApiException) {
                _failures.emit(ReleaseActionFailure(action, e.error))
            }
        }
    }

    private fun read(quiet: Boolean) {
        job?.cancel()
        if (!quiet) _state.update { it.copy(loading = true) }
        job = scope.launch {
            try {
                val releases = source.releases()
                _state.update { s ->
                    val selected = s.selectedId?.takeIf { id -> releases.any { it.id == id } } ?: releases.firstOrNull()?.id
                    s.copy(releases = releases, selectedId = selected, loading = false, loaded = true, error = null)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubApiException) {
                _state.update { it.copy(loading = false, loaded = true, error = e.error) }
            }
        }
    }
}
