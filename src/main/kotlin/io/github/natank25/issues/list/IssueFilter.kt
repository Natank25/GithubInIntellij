package io.github.natank25.issues.list

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.search.MilestoneFilter
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchQualifiers
import io.github.natank25.search.SearchSort

enum class StateFilter { OPEN, CLOSED, ALL }

data class IssueFilter(
    val state: StateFilter = StateFilter.OPEN,
    val author: PersonFilter = PersonFilter.Any,
    val assignee: PersonFilter = PersonFilter.Any,
    /** Issues must have every one of these labels. */
    val labels: List<String> = emptyList(),
    val milestone: MilestoneFilter = MilestoneFilter.Any,
    val sort: SearchSort = SearchSort.NEWEST,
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
        addAll(SearchQualifiers.author(filter.author))
        addAll(SearchQualifiers.assignee(filter.assignee))
        addAll(SearchQualifiers.labels(filter.labels))
        addAll(SearchQualifiers.milestone(filter.milestone))
        addAll(SearchQualifiers.sort(filter.sort))
        addAll(SearchQualifiers.text(filter.text))
    }.joinToString(" ")

    internal fun quote(value: String): String = SearchQualifiers.quote(value)
}
