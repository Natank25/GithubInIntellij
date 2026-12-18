package io.github.natank25.api.model

import io.github.natank25.api.RepoCoordinates

/** An issue or pull request with its repository, in a list that spans repositories. */
sealed interface WorkItem {
    val repo: RepoCoordinates
    val number: Int
    val title: String
    val url: String
    val updatedAt: java.time.Instant

    data class IssueItem(override val repo: RepoCoordinates, val issue: Issue) : WorkItem {
        override val number get() = issue.number
        override val title get() = issue.title
        override val url get() = issue.url
        override val updatedAt get() = issue.updatedAt
    }

    data class PullRequestItem(override val repo: RepoCoordinates, val pullRequest: PullRequest) : WorkItem {
        override val number get() = pullRequest.number
        override val title get() = pullRequest.title
        override val url get() = pullRequest.url
        override val updatedAt get() = pullRequest.updatedAt
    }
}

/** One part of "My Work": the first [items] of [total]. */
data class WorkSection(val items: List<WorkItem>, val total: Int)

/** What waits for the signed-in user in every repository of a server. */
data class MyWork(val reviewRequests: WorkSection, val authored: WorkSection, val assigned: WorkSection)
