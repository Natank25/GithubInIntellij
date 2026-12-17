package io.github.natank25.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphQLQueriesTest {
    @Test
    fun `every document loads and imports each fragment once`() {
        for (name in listOf(
            "issues/searchIssues", "issues/issueDetail", "issues/addComment", "issues/updateComment", "issues/deleteComment",
            "issues/createIssue", "issues/updateIssue", "issues/createLinkedBranch", "issues/issueSummary", "issues/issueType",
            "projects/repositoryProjects", "projects/projectFields", "projects/projectItems", "projects/projectViews", "projects/updateProjectView", "projects/setItemValue", "projects/clearItemField", "projects/addProjectItem", "projects/addProjectDraft", "projects/archiveProjectItem", "projects/deleteProjectItem", "projects/convertProjectDraft", "projects/setItemPosition", "issues/closeIssue", "issues/reopenIssue",
            "repository/repositoryId", "repository/issueTemplates",
            "repository/labels", "repository/assignableUsers", "repository/milestones", "user/viewer",
            "pullRequests/searchPullRequests", "pullRequests/pullRequestDetail", "pullRequests/addReview", "pullRequests/pendingReview", "pullRequests/addReviewThread",
            "pullRequests/submitPendingReview", "pullRequests/deleteReview",
            "repository/issueOrPullRequest", "pullRequests/reviewThreads", "pullRequests/replyToThread",
            "pullRequests/resolveThread", "pullRequests/unresolveThread", "pullRequests/updateReviewComment",
            "pullRequests/deleteReviewComment",
        )) {
            val text = GraphQLQueries.load(name)
            assertTrue(name, text.startsWith("query ") || text.startsWith("mutation "))
            assertTrue(name, !text.contains("#import"))
        }
        val search = GraphQLQueries.load("issues/searchIssues")
        assertEquals(1, Regex("fragment IssueFields").findAll(search).count())
        val prSearch = GraphQLQueries.load("pullRequests/searchPullRequests")
        assertEquals(1, Regex("fragment PullRequestFields").findAll(prSearch).count())
        val detail = GraphQLQueries.load("issues/issueDetail")
        assertEquals(1, Regex("fragment IssueFields").findAll(detail).count())
        assertEquals(1, Regex("fragment CommentFields").findAll(detail).count())
    }
}
