package io.github.natank25.pullrequests.list

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchQualifiers
import io.github.natank25.search.SearchSort

enum class PullRequestStateFilter { OPEN, CLOSED, MERGED, ALL }

/** Where the pull request stands in review, from the signed-in user's point of view or overall. */
enum class ReviewFilter(val qualifier: String?) {
    ANY(null),
    REQUESTED_FROM_ME("review-requested:@me"),
    REVIEWED_BY_ME("reviewed-by:@me"),
    NONE("review:none"),
    REQUIRED("review:required"),
    APPROVED("review:approved"),
    CHANGES_REQUESTED("review:changes_requested"),
}

enum class DraftFilter(val qualifier: String?) { ANY(null), DRAFT("draft:true"), READY("draft:false") }

data class PullRequestFilter(
    val state: PullRequestStateFilter = PullRequestStateFilter.OPEN,
    val author: PersonFilter = PersonFilter.Any,
    val assignee: PersonFilter = PersonFilter.Any,
    val review: ReviewFilter = ReviewFilter.ANY,
    val draft: DraftFilter = DraftFilter.ANY,
    /** Pull requests must have every one of these labels. */
    val labels: List<String> = emptyList(),
    /** Only pull requests into this branch; null for any. */
    val baseBranch: String? = null,
    val sort: SearchSort = SearchSort.RECENTLY_UPDATED,
    /** Free text, passed through to GitHub search as typed, so it may contain extra qualifiers. */
    val text: String = "",
)

/** Turns a [PullRequestFilter] into GitHub search syntax for one repository. */
object PullRequestQueryBuilder {
    fun build(repo: RepoCoordinates, filter: PullRequestFilter): String = buildList {
        add("repo:${repo.fullName}")
        add("is:pr")
        when (filter.state) {
            PullRequestStateFilter.OPEN -> add("is:open")
            PullRequestStateFilter.CLOSED -> addAll(listOf("is:closed", "is:unmerged"))
            PullRequestStateFilter.MERGED -> add("is:merged")
            PullRequestStateFilter.ALL -> Unit
        }
        addAll(SearchQualifiers.author(filter.author))
        addAll(SearchQualifiers.assignee(filter.assignee))
        filter.review.qualifier?.let(::add)
        filter.draft.qualifier?.let(::add)
        addAll(SearchQualifiers.labels(filter.labels))
        filter.baseBranch?.takeIf { it.isNotBlank() }?.let { add("base:${SearchQualifiers.quote(it)}") }
        addAll(SearchQualifiers.sort(filter.sort))
        addAll(SearchQualifiers.text(filter.text))
    }.joinToString(" ")
}
