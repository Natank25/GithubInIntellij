package io.github.natank25.issues.list

import io.github.natank25.search.PersonFilter
import io.github.natank25.search.MilestoneFilter
import io.github.natank25.search.SearchSort
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import org.junit.Assert.assertEquals
import org.junit.Test

class SearchQueryBuilderTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `default filter is open issues, newest first`() {
        assertEquals("repo:octo/hello is:issue is:open sort:created-desc", SearchQueryBuilder.build(repo, IssueFilter()))
    }

    @Test
    fun `every field becomes a qualifier`() {
        val filter = IssueFilter(
            state = StateFilter.CLOSED,
            author = PersonFilter.User("octocat"),
            assignee = PersonFilter.Me,
            labels = listOf("bug", "good first issue"),
            milestone = MilestoneFilter.Titled("v1.0"),
            sort = SearchSort.MOST_COMMENTED,
            text = "  crash on start  ",
        )
        assertEquals(
            "repo:octo/hello is:issue is:closed author:octocat assignee:@me label:bug label:\"good first issue\" " +
                "milestone:v1.0 sort:comments-desc crash on start",
            SearchQueryBuilder.build(repo, filter),
        )
    }

    @Test
    fun `all states, nobody assigned, no milestone`() {
        val filter = IssueFilter(state = StateFilter.ALL, assignee = PersonFilter.Nobody, milestone = MilestoneFilter.None, sort = SearchSort.OLDEST)
        assertEquals("repo:octo/hello is:issue no:assignee no:milestone sort:created-asc", SearchQueryBuilder.build(repo, filter))
    }

    @Test
    fun `author me and nobody`() {
        assertEquals(
            "repo:octo/hello is:issue is:open author:@me sort:updated-desc",
            SearchQueryBuilder.build(repo, IssueFilter(author = PersonFilter.Me, sort = SearchSort.RECENTLY_UPDATED)),
        )
        // "Nobody" is not a valid author filter and is ignored.
        assertEquals("repo:octo/hello is:issue is:open sort:created-desc", SearchQueryBuilder.build(repo, IssueFilter(author = PersonFilter.Nobody)))
    }

    @Test
    fun `quoting`() {
        assertEquals("bug", SearchQueryBuilder.quote("bug"))
        assertEquals("\"area: ui\"", SearchQueryBuilder.quote("area: ui"))
        assertEquals("\"say hi\"", SearchQueryBuilder.quote("say \"hi\""))
        assertEquals("\"(beta)\"", SearchQueryBuilder.quote("(beta)"))
        assertEquals("\"\"", SearchQueryBuilder.quote("  "))
    }

    @Test
    fun `blank labels are skipped`() {
        assertEquals("repo:octo/hello is:issue is:open sort:created-desc", SearchQueryBuilder.build(repo, IssueFilter(labels = listOf(" "))))
    }
}
