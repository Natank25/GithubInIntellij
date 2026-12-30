package io.github.natank25.notifications

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.SubjectStatesApi
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.NotificationsApi
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.CoroutineScope
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * The inbox of the account on the selected repository's server (github.com without one), read from startup so the
 * tool window's button can show unread notifications.
 */
@Service(Service.Level.PROJECT)
class GitHubNotificationsService(private val project: Project, scope: CoroutineScope) {
    private val apis = ConcurrentHashMap<GitHubServer, NotificationsApi>()

    /** The server the inbox is read from. */
    val server: GitHubServer get() = project.service<GitHubRepoContext>().selected.value?.server ?: GitHubServer.GITHUB_COM

    val viewModel = NotificationsViewModel(scope, object : NotificationsSource {
        override suspend fun list(all: Boolean, participating: Boolean, ifModifiedSince: String?): NotificationsPage =
            api().list(all, participating, ifModifiedSince)
        override suspend fun markRead(threadId: String) = api().markRead(threadId)
        override suspend fun markDone(threadId: String) = api().markDone(threadId)
        override suspend fun unsubscribe(threadId: String) = api().unsubscribe(threadId)
        override suspend fun markAllRead(repository: String?, before: Instant) = api().markAllRead(repository, before)
        override suspend fun subjectStates(repository: String, numbers: List<Int>) = statesApi().states(repository, numbers)
    })

    private val tracker = NewNotifications()

    init {
        // Popups for what is new since the last read; a changed filter or server reads a new inbox, whose first
        // read is only remembered.
        scope.launch {
            viewModel.state.map { Triple(it.loaded, it.filter.showRead to it.filter.participating, it.threads) }
                .distinctUntilChanged()
                .collect { (loaded, _, threads) ->
                    if (!loaded) tracker.reset()
                    else service<NotificationPopups>().show(project, server, tracker.update(threads))
                }
        }
    }

    private var started = false
    private var startedOn: GitHubServer? = null

    /** Starts reading, and reads again from scratch when the server changed. */
    @Synchronized
    fun ensureStarted() {
        if (started && startedOn == server) return
        if (started) tracker.reset()
        started = true
        startedOn = server
        viewModel.start()
    }

    private val statesApis = ConcurrentHashMap<GitHubServer, SubjectStatesApi>()

    private fun statesApi(): SubjectStatesApi = statesApis.computeIfAbsent(server) {
        SubjectStatesApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    private fun api(): NotificationsApi = apis.computeIfAbsent(server) {
        NotificationsApi(GitHubRestClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }
}
