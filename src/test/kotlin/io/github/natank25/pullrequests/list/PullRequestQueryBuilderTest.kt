package io.github.natank25.pullrequests.list

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchSort
import org.junit.Assert.assertEquals
import org.junit.Test

class PullRequestQueryBuilderTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private fun build(filter: PullRequestFilter) = PullRequestQueryBuilder.build(repo, filter)

    @Test
    fun `defaults to open pull requests, recently updated first`() {
        assertEquals("repo:octo/hello is:pr is:open sort:updated-desc", build(PullRequestFilter()))
    }

    @Test
    fun `states`() {
        assertEquals("repo:octo/hello is:pr is:closed is:unmerged sort:updated-desc", build(PullRequestFilter(state = PullRequestStateFilter.CLOSED)))
        assertEquals("repo:octo/hello is:pr is:merged sort:updated-desc", build(PullRequestFilter(state = PullRequestStateFilter.MERGED)))
        assertEquals("repo:octo/hello is:pr sort:updated-desc", build(PullRequestFilter(state = PullRequestStateFilter.ALL)))
    }

    @Test
    fun `every review filter`() {
        val expected = mapOf(
            ReviewFilter.ANY to null,
            ReviewFilter.REQUESTED_FROM_ME to "review-requested:@me",
            ReviewFilter.REVIEWED_BY_ME to "reviewed-by:@me",
            ReviewFilter.NONE to "review:none",
            ReviewFilter.REQUIRED to "review:required",
            ReviewFilter.APPROVED to "review:approved",
            ReviewFilter.CHANGES_REQUESTED to "review:changes_requested",
        )
        for ((review, term) in expected) {
            val query = build(PullRequestFilter(review = review))
            assertEquals(listOfNotNull("repo:octo/hello", "is:pr", "is:open", term, "sort:updated-desc").joinToString(" "), query)
        }
    }

    @Test
    fun `people, draft, labels, base branch, sort and text`() {
        val query = build(PullRequestFilter(
            author = PersonFilter.Me,
            assignee = PersonFilter.User("mona lisa"),
            draft = DraftFilter.READY,
            labels = listOf("bug", "needs review"),
            baseBranch = "release/1.0",
            sort = SearchSort.OLDEST,
            text = "  crash  ",
        ))
        assertEquals(
            "repo:octo/hello is:pr is:open author:@me assignee:\"mona lisa\" draft:false label:bug label:\"needs review\" " +
                "base:release/1.0 sort:created-asc crash",
            query,
        )
    }

    @Test
    fun `nobody assigned and drafts only`() {
        assertEquals(
            "repo:octo/hello is:pr is:open no:assignee draft:true sort:updated-desc",
            build(PullRequestFilter(assignee = PersonFilter.Nobody, draft = DraftFilter.DRAFT)),
        )
    }
}
