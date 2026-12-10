package io.github.natank25.projects

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubGraphQLClient
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.ProjectsApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.SingleSelectField
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.TtlCache
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.minutes

/** The single entry point for GitHub Projects (v2) reads and writes, plus the board's remembered choices. */
@Service(Service.Level.PROJECT)
class ProjectsRepository(private val project: Project) {
    private val apis = ConcurrentHashMap<GitHubServer, ProjectsApi>()
    private val projects = TtlCache<RepoCoordinates, List<ProjectSummary>>(CACHE_TTL)
    private val fields = TtlCache<String, List<SingleSelectField>>(CACHE_TTL)

    suspend fun projects(repo: RepoCoordinates, refresh: Boolean = false): List<ProjectSummary> {
        if (refresh) projects.invalidate(repo)
        return projects.getOrLoad(repo) { api(repo.server).projects(repo) }
    }

    suspend fun singleSelectFields(server: GitHubServer, projectId: String, refresh: Boolean = false): List<SingleSelectField> {
        if (refresh) fields.invalidate(projectId)
        return fields.getOrLoad(projectId) { api(server).singleSelectFields(projectId) }
    }

    suspend fun items(server: GitHubServer, projectId: String, fieldName: String): List<ProjectItem> =
        api(server).items(projectId, fieldName)

    suspend fun setOption(server: GitHubServer, projectId: String, itemId: String, fieldId: String, optionId: String?) =
        api(server).setOption(projectId, itemId, fieldId, optionId)

    /** The project last shown on the board for [repo]. */
    fun rememberedProject(repo: RepoCoordinates): String? = properties.getValue("$KEY.project.${repo.toKey()}")
    fun rememberProject(repo: RepoCoordinates, projectId: String) = properties.setValue("$KEY.project.${repo.toKey()}", projectId)

    /** The field last used as columns for [projectId]. */
    fun rememberedField(projectId: String): String? = properties.getValue("$KEY.field.$projectId")
    fun rememberField(projectId: String, fieldId: String) = properties.setValue("$KEY.field.$projectId", fieldId)

    private val properties get() = PropertiesComponent.getInstance(project)

    private fun api(server: GitHubServer): ProjectsApi = apis.computeIfAbsent(server) {
        ProjectsApi(GitHubGraphQLClient(it, token = { project.service<GitHubAuthService>().token(it) }))
    }

    private companion object {
        const val KEY = "io.github.natank25.board"
        val CACHE_TTL = 5.minutes
    }
}
