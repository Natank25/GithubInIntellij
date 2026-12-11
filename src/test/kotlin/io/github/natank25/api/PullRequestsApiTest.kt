package io.github.natank25.api

import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.ClosingIssue
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.ReviewState
import io.github.natank25.api.model.ReviewerState
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestsApiTest {
    private fun search() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("searchPullRequests.json")) }
        http to PullRequestsApi(testClient(http)).searchPullRequests("repo:octo/hello is:pr", after = "abc")
    }

    @Test
    fun `sends the query and paging variables`() {
        val (http, _) = search()
        val request = http.requests.single()
        assertTrue(request.query, request.query.contains("... on PullRequest"))
        assertEquals("repo:octo/hello is:pr", request.variables["query"]!!.jsonPrimitive.content)
        assertEquals("abc", request.variables["after"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parses pull requests and drops other search results`() {
        val (_, page) = search()
        assertEquals(listOf(7, 5, 3), page.items.map { it.number })
        assertEquals(42, page.totalCount)
        assertTrue(page.hasNextPage)
        assertEquals("Y3Vyc29yOjM=", page.endCursor)
    }

    @Test
    fun `an open draft from a fork, waiting for a required check`() {
        val pr = search().second.items[0]
        assertEquals(PullRequestState.OPEN, pr.state)
        assertTrue(pr.isDraft)
        assertEquals("contributor:dark-mode", pr.headLabel)
        assertEquals("main", pr.baseRefName)
        assertEquals(ReviewDecision.REVIEW_REQUIRED, pr.reviewDecision)
        assertEquals("EXPECTED is a required check that has not reported", ChecksState.PENDING, pr.checks)
        assertEquals(listOf("ui"), pr.labels.map { it.name })
        assertEquals(3, pr.commentCount)
    }

    @Test
    fun `a merged pull request from the same repository`() {
        val pr = search().second.items[1]
        assertEquals(PullRequestState.MERGED, pr.state)
        assertFalse(pr.isDraft)
        assertNull("no owner prefix for a branch in the same repository", pr.headOwner)
        assertEquals("fix-crash", pr.headLabel)
        assertEquals(ReviewDecision.APPROVED, pr.reviewDecision)
        assertEquals("ERROR counts as failing", ChecksState.FAILURE, pr.checks)
        assertEquals("v1.0", pr.milestone?.title)
        assertEquals(listOf("octo"), pr.assignees.map { it.login })
    }

    @Test
    fun `missing fields, a deleted author and unknown values do not fail the page`() {
        val pr = search().second.items[2]
        assertEquals(PullRequestState.CLOSED, pr.state)
        assertNull(pr.author)
        assertNull(pr.reviewDecision)
        assertNull(pr.checks)
        assertNull(pr.headOwner)
    }
}

class PullRequestDetailApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    private fun detail() = runBlocking {
        PullRequestsApi(testClient(FakeHttpExecutor { ok(fixture("pullRequestDetail.json")) })).pullRequestDetail(repo, 7)
    }

    @Test
    fun `header, body and merge state`() {
        val d = detail()
        assertEquals(7, d.pullRequest.number)
        assertEquals("Adds a **dark** theme. Closes #3", d.body)
        assertEquals(3, d.commitCount)
        assertEquals(Mergeable.MERGEABLE, d.mergeable)
        assertEquals("BLOCKED", d.mergeStateStatus)
        assertFalse(d.viewerIsAuthor)
        assertEquals("0123456789abcdef0123456789abcdef01234567", d.headRefOid)
        assertEquals(listOf(ClosingIssue(3, "No dark mode", "https://github.com/octo/hello/issues/3", "octo/hello", isOpen = true)), d.closingIssues)
    }

    @Test
    fun `reviewers are pending requests first, a re-requested reviewer only once`() {
        assertEquals(
            listOf("hubot" to ReviewerState.REQUESTED, "design" to ReviewerState.REQUESTED, "octocat" to ReviewerState.CHANGES_REQUESTED),
            detail().reviewers.map { it.name to it.state },
        )
    }

    @Test
    fun `checks from check runs and commit statuses`() {
        assertEquals(
            listOf(
                Check("build", "CI", CheckState.SUCCESS, "https://github.com/octo/hello/actions/runs/1"),
                Check("test", "GitHub Actions", CheckState.FAILURE, null),
                Check("lint", null, CheckState.PENDING, null),
                Check("deploy", null, CheckState.NEUTRAL, null),
                Check("ci/legacy", "Build errored", CheckState.FAILURE, "https://ci.example.invalid/1"),
            ),
            detail().checks,
        )
    }

    @Test
    fun `timeline with commits, reviews and pull request events, without drafts and unknown types`() {
        val t = detail().timeline
        assertEquals(
            listOf("Commit", "Commit", "ReviewRequested", "Review", "Comment", "ForcePushed", "BaseRefChanged",
                "DraftChanged", "DraftChanged", "Merged", "HeadRefDeleted"),
            t.map { it::class.simpleName },
        )
        val commit = t[1] as TimelineItem.Commit
        assertNull(commit.actor)
        assertEquals("Someone Else", commit.authorName)
        assertEquals("design", (t[2] as TimelineItem.ReviewRequested).reviewer)
        val review = t[3] as TimelineItem.Review
        assertEquals(ReviewState.CHANGES_REQUESTED, review.state)
        assertEquals(2, review.codeCommentCount)
        assertEquals("submittedAt wins over createdAt", java.time.Instant.parse("2026-11-02T10:00:00Z"), review.createdAt)
        assertEquals(TimelineItem.ForcePushed(null, java.time.Instant.parse("2026-11-02T13:00:00Z"), "bbbbbbb", null), t[5])
        assertEquals(listOf(false, true), t.filterIsInstance<TimelineItem.DraftChanged>().map { it.ready })
        assertEquals("main", (t[9] as TimelineItem.Merged).into)
    }

    @Test
    fun `a missing pull request is NotFound`() {
        val api = PullRequestsApi(testClient(FakeHttpExecutor { ok("""{"data":{"repository":{"pullRequest":null}}}""") }))
        val error = assertThrows(GitHubApiException::class.java) { runBlocking { api.pullRequestDetail(repo, 99) } }
        assertTrue(error.error is GitHubApiError.NotFound)
    }

    @Test
    fun `submitting a review sends the event and omits an empty body`() = runBlocking {
        val http = FakeHttpExecutor { ok("""{"data":{"addPullRequestReview":{"pullRequestReview":{"id":"R","state":"APPROVED"}}}}""") }
        val api = PullRequestsApi(testClient(http))
        api.submitReview("PR_7", ReviewEvent.APPROVE, "  ")
        api.submitReview("PR_7", ReviewEvent.REQUEST_CHANGES, "Please fix")
        val (approve, changes) = http.requests
        assertTrue(approve.query.contains("addPullRequestReview"))
        assertEquals("APPROVE", approve.variables["event"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, approve.variables["body"])
        assertEquals("REQUEST_CHANGES", changes.variables["event"]!!.jsonPrimitive.content)
        assertEquals("Please fix", changes.variables["body"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tells pull requests from issues`() = runBlocking {
        val answers = ArrayDeque(listOf(
            """{"data":{"repository":{"issueOrPullRequest":{"__typename":"PullRequest"}}}}""",
            """{"data":{"repository":{"issueOrPullRequest":{"__typename":"Issue"}}}}""",
            """{"data":{"repository":{"issueOrPullRequest":null}}}""",
        ))
        val api = PullRequestsApi(testClient(FakeHttpExecutor { ok(answers.removeFirst()) }))
        assertEquals(true, api.isPullRequest(repo, 7))
        assertEquals(false, api.isPullRequest(repo, 3))
        assertNull(api.isPullRequest(repo, 999))
    }
}
