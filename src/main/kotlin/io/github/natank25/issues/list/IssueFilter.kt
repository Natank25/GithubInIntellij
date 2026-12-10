package io.github.natank25.issues.list

import io.github.natank25.api.RepoCoordinates

enum class StateFilter { OPEN, CLOSED, ALL }

/** Sort orders GitHub search supports, with their `sort:` qualifier. */
enum class IssueSort(val qualifier: String) {
    NEWEST("created-desc"),
    OLDEST("created-asc"),
    RECENTLY_UPDATED("updated-desc"),
    MOST_COMMENTED("comments-desc"),
}

/** A person-based filter (author or assignee). [Nobody] only makes sense for assignees. */
sealed interface PersonFilter {
    data object Any : PersonFilter
    data object Me : PersonFilter
    data object Nobody : PersonFilter
    data class User(val login: String) : PersonFilter
}

sealed interface MilestoneFilter {
    data object Any : MilestoneFilter
    data object None : MilestoneFilter
    data class Titled(val title: String) : MilestoneFilter
}

data class IssueFilter(
    val state: StateFilter = StateFilter.OPEN,
    val author: PersonFilter = PersonFilter.Any,
    val assignee: PersonFilter = PersonFilter.Any,
    /** Issues must have every one of these labels. */
    val labels: List<String> = emptyList(),
    val milestone: MilestoneFilter = MilestoneFilter.Any,
    val sort: IssueSort = IssueSort.NEWEST,
    /** Free text, passed through to GitHub search as typed, so it may contain extra qualifiers. */
    val text: String = "",
)

/** Turns an [IssueFilter] into GitHub search syntax for one repository. */
object SearchQueryBuilder {
    fun build(repo: RepoCoordinates, filter: IssueFilter): String = buildList {
        add("repo:${repo.fullName}")
        add("is:issue")
        when (filter.state) {
            StateFilter.OPEN -> add("is:open")
            StateFilter.CLOSED -> add("is:closed")
            StateFilter.ALL -> Unit
        }
        when (val author = filter.author) {
            PersonFilter.Me -> add("author:@me")
            is PersonFilter.User -> add("author:${quote(author.login)}")
            PersonFilter.Any, PersonFilter.Nobody -> Unit
        }
        when (val assignee = filter.assignee) {
            PersonFilter.Me -> add("assignee:@me")
            PersonFilter.Nobody -> add("no:assignee")
            is PersonFilter.User -> add("assignee:${quote(assignee.login)}")
            PersonFilter.Any -> Unit
        }
        filter.labels.filter { it.isNotBlank() }.forEach { add("label:${quote(it)}") }
        when (val milestone = filter.milestone) {
            MilestoneFilter.None -> add("no:milestone")
            is MilestoneFilter.Titled -> add("milestone:${quote(milestone.title)}")
            MilestoneFilter.Any -> Unit
        }
        add("sort:${filter.sort.qualifier}")
        filter.text.trim().takeIf { it.isNotEmpty() }?.let(::add)
    }.joinToString(" ")

    /**
     * Quotes a qualifier value when it contains spaces or search syntax. GitHub search has no escape for `"`,
     * so double quotes are dropped.
     */
    internal fun quote(value: String): String {
        val clean = value.replace("\"", "").trim()
        return if (clean.isEmpty() || clean.any { it.isWhitespace() || it in ":(),\\" }) "\"$clean\"" else clean
    }
}
