package io.github.natank25.notifications

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.SubjectsApi
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.NotificationsApi
import io.github.natank25.api.model.NotificationsPage
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.intellij.openapi.wm.ToolWindowManager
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
        override suspend fun subjects(repository: String, numbers: List<Int>) = subjectsApi().subjects(repository, numbers)
        override suspend fun thread(repository: String, number: Int) = subjectsApi().thread(repository, number)
        override suspend fun ciRun(notification: GitHubNotification): CiRun? {
            val repo = NotificationOpener.repoOf(server, notification) ?: return null
            val branch = CiRuns.workflowAndBranch(notification.title)?.second ?: return null
            val api = actionsApi()
            val run = CiRuns.match(notification, api.runs(repo, branch, CI_RUNS)) ?: return null
            return CiRun(run, api.jobs(repo, run.id))
        }
    })

    /** Requests from popups to show threads in the tool window, taken by its panel once it lists them. */
    private val _reveal = MutableStateFlow<List<String>>(emptyList())
    val revealRequests: StateFlow<List<String>> = _reveal.asStateFlow()

    /** Opens the tool window on [ids]: selected (the first) and expanded, shown even if the filter hides them. */
    fun reveal(ids: List<String>) {
        _reveal.value = ids
        ToolWindowManager.getInstance(project).getToolWindow(NotificationsToolWindowFactory.ID)?.activate(null)
    }

    /** The panel took [ids]. */
    internal fun revealed(ids: List<String>) {
        _reveal.compareAndSet(ids, emptyList())
    }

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

    private val subjectsApis = ConcurrentHashMap<GitHubServer, SubjectsApi>()
    private val actionsApis = ConcurrentHashMap<GitHubServer, ActionsApi>()

    private fun subjectsApi(): SubjectsApi = subjectsApis.computeIfAbsent(server) {
        SubjectsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    internal fun actionsApi(): ActionsApi = actionsApis.computeIfAbsent(server) {
        ActionsApi(GitHubRestClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    companion object {
        private const val CI_RUNS = 30
    }

    private fun api(): NotificationsApi = apis.computeIfAbsent(server) {
        NotificationsApi(GitHubRestClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }
}
