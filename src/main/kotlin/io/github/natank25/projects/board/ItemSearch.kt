package io.github.natank25.projects.board

import io.github.natank25.api.model.ProjectSummary

/** Finding an issue or pull request to add to a project, and which project to add one to; no Swing. */
object ItemSearch {
    /** An issue or pull request found by the search: [id] is its node id, what GitHub's mutations take. */
    data class Candidate(val id: String, val number: Int, val title: String, val pullRequest: Boolean)

    /**
     * The GitHub search for [text] among the repository's issues ([pullRequests] false) or pull requests: every
     * state when something is typed, the open ones recently updated when not. A number may start with "#".
     */
    fun query(repository: String, text: String, pullRequests: Boolean): String {
        val typed = text.trim().let { if (it.matches(NUMBER)) it.removePrefix("#") else it }
        val kind = if (pullRequests) "is:pr" else "is:issue"
        return if (typed.isEmpty()) "repo:$repository $kind is:open sort:updated-desc" else "repo:$repository $kind $typed"
    }

    /**
     * Issues and pull requests together, without the ones already in the project ([present], node ids): the one
     * numbered as typed first, then the newest.
     */
    fun merge(text: String, issues: List<Candidate>, pullRequests: List<Candidate>, present: Set<String>): List<Candidate> {
        val number = text.trim().takeIf { it.matches(NUMBER) }?.removePrefix("#")?.toIntOrNull()
        return (issues + pullRequests).distinctBy { it.id }.filterNot { it.id in present }
            .sortedWith(compareBy<Candidate> { it.number != number }.thenByDescending { it.number })
    }

    /** The remembered project first (the board's last one), then the others in GitHub's order. */
    fun orderedProjects(projects: List<ProjectSummary>, rememberedId: String?): List<ProjectSummary> =
        projects.sortedBy { it.id != rememberedId }

    private val NUMBER = Regex("#?\\d+")
}
