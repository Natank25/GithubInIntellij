package io.github.natank25.issues.vcs

import com.intellij.openapi.application.JBProtocolCommand
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.ProjectManager
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.pullrequests.detail.NumberLinks
import io.github.natank25.repo.GitHubRepoContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class OpenGitHubReferenceCommand : JBProtocolCommand("ghinplace") {
    override suspend fun execute(target: String?, parameters: Map<String, String>, fragment: String?): String? {
        if (target != "open") return null
        val repoKey = parameters["repo"]?.takeIf(String::isNotBlank) ?: return null
        val projectLocationHash = parameters["project"]
        val number = parameters["number"]?.toIntOrNull()?.takeIf { it > 0 } ?: return null

        val match = withContext(Dispatchers.EDT) {
            val candidates = ProjectManager.getInstance().openProjects.mapNotNull { project ->
                if (project.isDisposed) return@mapNotNull null
                val repo = project.service<GitHubRepoContext>().repositories.value.firstOrNull { it.toKey() == repoKey }
                repo?.let { project to it }
            }
            candidates.firstOrNull { it.first.locationHash == projectLocationHash } ?: candidates.firstOrNull()
        } ?: return MyMessageBundle.message("issue.reference.project.missing")

        withContext(Dispatchers.EDT) {
            val (project, repo) = match
            NumberLinks.open(
                project,
                project.service<PluginScope>().scope,
                repo,
                number,
                openOnGitHubIfTypeUnknown = false,
            )
        }
        return null
    }
}