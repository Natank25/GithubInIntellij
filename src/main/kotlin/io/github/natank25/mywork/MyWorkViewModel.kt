package io.github.natank25.mywork

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.model.MyWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MyWorkState(
    /** The server whose repositories are searched. */
    val server: GitHubServer? = null,
    val work: MyWork? = null,
    val loading: Boolean = false,
    val error: GitHubApiError? = null,
)

/** The signed-in user's review requests, open pull requests and assigned issues on one server. No Swing. */
class MyWorkViewModel(private val scope: CoroutineScope, private val load: suspend (GitHubServer) -> MyWork) {
    private val _state = MutableStateFlow(MyWorkState())
    val state: StateFlow<MyWorkState> = _state.asStateFlow()

    private var job: Job? = null

    /** Searches [server] from now on; a new server starts empty. */
    fun setServer(server: GitHubServer) {
        if (server == _state.value.server) return
        job?.cancel()
        _state.value = MyWorkState(server = server)
        refresh()
    }

    /** Reads again, showing that it does. */
    fun refresh() = read(quiet = false)

    /** Reads again without the loading state, keeping what is shown until the answer (live refresh). */
    fun refreshQuietly() {
        if (job?.isActive == true) return
        read(quiet = true)
    }

    private fun read(quiet: Boolean) {
        val server = _state.value.server ?: return
        job?.cancel()
        if (!quiet) _state.update { it.copy(loading = true) }
        job = scope.launch {
            try {
                val work = load(server)
                _state.update { if (it.server == server) it.copy(work = work, loading = false, error = null) else it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubApiException) {
                _state.update { if (it.server == server) it.copy(loading = false, error = e.error) else it }
            }
        }
    }
}
