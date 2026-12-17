package io.github.natank25.projects

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.ProjectsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.TtlCache
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

/** The single entry point for GitHub Projects (v2) reads and writes, plus the board's remembered choices. */
@Service(Service.Level.PROJECT)
class ProjectsRepository(private val project: Project) {
    private val apis = ConcurrentHashMap<GitHubServer, ProjectsApi>()
    private val projects = TtlCache<RepoCoordinates, List<ProjectSummary>>(CACHE_TTL)
    private val fields = TtlCache<String, List<ProjectField>>(CACHE_TTL)
    private val views = TtlCache<String, List<ProjectView>>(CACHE_TTL)

    suspend fun projects(repo: RepoCoordinates, refresh: Boolean = false): List<ProjectSummary> {
        if (refresh) projects.invalidate(repo)
        return projects.getOrLoad(repo) { api(repo.server).projects(repo) }
    }

    suspend fun fields(server: GitHubServer, projectId: String, refresh: Boolean = false): List<ProjectField> {
        if (refresh) fields.invalidate(projectId)
        return fields.getOrLoad(projectId) { api(server).fields(projectId) }
    }

    suspend fun views(server: GitHubServer, projectId: String, refresh: Boolean = false): List<ProjectView> {
        if (refresh) views.invalidate(projectId)
        return views.getOrLoad(projectId) { api(server).views(projectId) }
    }

    suspend fun items(server: GitHubServer, projectId: String, query: String?): List<ProjectItem> = api(server).items(projectId, query)

    suspend fun setPosition(server: GitHubServer, projectId: String, itemId: String, afterId: String?) = api(server).setPosition(projectId, itemId, afterId)
    suspend fun addItem(server: GitHubServer, projectId: String, contentId: String): ProjectItem = api(server).addItem(projectId, contentId)
    suspend fun addDraft(server: GitHubServer, projectId: String, title: String, body: String?): ProjectItem = api(server).addDraft(projectId, title, body)
    suspend fun archiveItem(server: GitHubServer, projectId: String, itemId: String) = api(server).archiveItem(projectId, itemId)
    suspend fun deleteItem(server: GitHubServer, projectId: String, itemId: String) = api(server).deleteItem(projectId, itemId)
    suspend fun convertDraft(server: GitHubServer, itemId: String, repositoryId: String): ProjectItem = api(server).convertDraft(itemId, repositoryId)

    /** Saves a view on GitHub; the cached views are dropped so the next load reads it back. */
    suspend fun updateView(server: GitHubServer, projectId: String, viewId: String, layout: ViewLayout?, filter: String, visibleFieldIds: List<String>) {
        api(server).updateView(viewId, layout, filter, visibleFieldIds)
        views.invalidate(projectId)
    }

    suspend fun setValue(server: GitHubServer, projectId: String, itemId: String, fieldId: String, value: FieldValue?) =
        api(server).setValue(projectId, itemId, fieldId, value)

    /** The project last shown on the board for [repo]. */
    fun rememberedProject(repo: RepoCoordinates): String? = properties.getValue("$KEY.project.${repo.toKey()}")
    fun rememberProject(repo: RepoCoordinates, projectId: String) = properties.setValue("$KEY.project.${repo.toKey()}", projectId)

    /** The view last shown for [projectId]. */
    fun rememberedView(projectId: String): String? = properties.getValue("$KEY.view.$projectId")
    fun rememberView(projectId: String, viewId: String) = properties.setValue("$KEY.view.$projectId", viewId)

    /** A view's settings that GitHub can't save (board columns, grouping, sorting), as saved in the IDE. */
    fun localViewSettings(viewId: String): String? = properties.getValue("$KEY.local.$viewId")
    fun rememberLocalViewSettings(viewId: String, encoded: String) = properties.setValue("$KEY.local.$viewId", encoded)

    private val properties get() = PropertiesComponent.getInstance(project)

    private fun api(server: GitHubServer): ProjectsApi = apis.computeIfAbsent(server) {
        ProjectsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    private companion object {
        const val KEY = "io.github.natank25.board"
        val CACHE_TTL = 5.minutes
    }
}
