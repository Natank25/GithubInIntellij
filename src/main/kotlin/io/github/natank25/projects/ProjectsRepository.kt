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

    suspend fun items(server: GitHubServer, projectId: String): List<ProjectItem> = api(server).items(projectId)

    suspend fun setValue(server: GitHubServer, projectId: String, itemId: String, fieldId: String, value: FieldValue?) =
        api(server).setValue(projectId, itemId, fieldId, value)

    /** The project last shown on the board for [repo]. */
    fun rememberedProject(repo: RepoCoordinates): String? = properties.getValue("$KEY.project.${repo.toKey()}")
    fun rememberProject(repo: RepoCoordinates, projectId: String) = properties.setValue("$KEY.project.${repo.toKey()}", projectId)

    /** The field last used as columns for [projectId]. */
    fun rememberedField(projectId: String): String? = properties.getValue("$KEY.field.$projectId")
    fun rememberField(projectId: String, fieldId: String) = properties.setValue("$KEY.field.$projectId", fieldId)

    /** "BOARD" or "TABLE": how [projectId] was last shown. */
    fun rememberedLayout(projectId: String): String? = properties.getValue("$KEY.layout.$projectId")
    fun rememberLayout(projectId: String, layout: String) = properties.setValue("$KEY.layout.$projectId", layout)

    /** The table's columns for [projectId] (field ids, in order) once changed in the IDE; null: GitHub's view's. */
    fun rememberedColumns(projectId: String): List<String>? = properties.getList("$KEY.columns.$projectId")
    fun rememberColumns(projectId: String, fieldIds: List<String>?) =
        if (fieldIds == null) properties.unsetValue("$KEY.columns.$projectId") else properties.setList("$KEY.columns.$projectId", fieldIds)

    private val properties get() = PropertiesComponent.getInstance(project)

    private fun api(server: GitHubServer): ProjectsApi = apis.computeIfAbsent(server) {
        ProjectsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    private companion object {
        const val KEY = "io.github.natank25.board"
        val CACHE_TTL = 5.minutes
    }
}
