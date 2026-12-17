package io.github.natank25.api

import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.ClosingIssue
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.MergeRequest
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.MilestoneChange
import io.github.natank25.api.model.NewPullRequest
import io.github.natank25.api.model.PullRequestCreateInfo
import io.github.natank25.api.model.PullRequestTemplate
import io.github.natank25.api.model.ReviewState
import io.github.natank25.api.model.ReviewerState
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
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

class PullRequestActionsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    private fun recording(answer: String = """{"data":{}}"""): Pair<FakeHttpExecutor, PullRequestsApi> {
        val http = FakeHttpExecutor { ok(answer) }
        return http to PullRequestsApi(testClient(http))
    }

    @Test
    fun `detail carries the merge settings, the head branch and reviewer IDs`() = runBlocking {
        val d = PullRequestsApi(testClient(FakeHttpExecutor { ok(fixture("pullRequestDetail.json")) })).pullRequestDetail(repo, 7)
        assertEquals(setOf(MergeMethod.MERGE, MergeMethod.SQUASH), d.repositorySettings.allowedMergeMethods)
        assertEquals(MergeMethod.SQUASH, d.repositorySettings.defaultMergeMethod)
        assertTrue(d.repositorySettings.viewerCanWrite)
        assertEquals("REF_dark_mode", d.headRefId)
        assertEquals("git@github.com:octo/hello.git", d.headRepository?.sshUrl)
        assertEquals(listOf("U_hubot" to false, "T_design" to true), d.reviewers.take(2).map { it.id to it.isTeam })
    }

    @Test
    fun `merge sends the method, the expected head and the commit text`() = runBlocking {
        val (http, api) = recording()
        api.merge("PR_7", MergeRequest(MergeMethod.SQUASH, "Title (#7)", " ", "abc123"))
        val input = http.requests.single().variables["input"]!!.jsonObject
        assertTrue(http.requests.single().query.contains("mergePullRequest"))
        assertEquals("PR_7", input["pullRequestId"]!!.jsonPrimitive.content)
        assertEquals("SQUASH", input["mergeMethod"]!!.jsonPrimitive.content)
        assertEquals("abc123", input["expectedHeadOid"]!!.jsonPrimitive.content)
        assertEquals("Title (#7)", input["commitHeadline"]!!.jsonPrimitive.content)
        assertFalse("a blank message leaves GitHub's default", "commitBody" in input)
    }

    @Test
    fun `a rebase sends no commit text`() {
        val input = mergeInput("PR_7", MergeRequest(MergeMethod.REBASE, "ignored", "ignored", "abc"))
        assertEquals(setOf("pullRequestId", "mergeMethod", "expectedHeadOid"), input.keys)
    }

    @Test
    fun `draft, ready, close and reopen use their mutations`() = runBlocking {
        val (http, api) = recording()
        api.setDraft("PR_7", true)
        api.setDraft("PR_7", false)
        api.setOpen("PR_7", false)
        api.setOpen("PR_7", true)
        assertEquals(
            listOf("convertPullRequestToDraft", "markPullRequestReadyForReview", "closePullRequest", "reopenPullRequest"),
            http.requests.map { r -> listOf("convertPullRequestToDraft", "markPullRequestReadyForReview", "closePullRequest", "reopenPullRequest").single { r.query.contains("$it(") } },
        )
        assertTrue(http.requests.all { it.variables["pullRequestId"]!!.jsonPrimitive.content == "PR_7" })
    }

    @Test
    fun `requesting reviews replaces users and teams`() = runBlocking {
        val (http, api) = recording()
        api.requestReviews("PR_7", listOf("U_1"), listOf("T_1", "T_2"))
        val request = http.requests.single()
        assertTrue(request.query.contains("union: false"))
        assertEquals(listOf("U_1"), request.variables["userIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("T_1", "T_2"), request.variables["teamIds"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun `labels and milestone go through updatePullRequest with pullRequestId`() = runBlocking {
        val (http, api) = recording()
        api.update("PR_7", IssueChanges(labelIds = listOf("L_1"), milestone = MilestoneChange.Clear))
        val input = http.requests.single().variables["input"]!!.jsonObject
        assertEquals(setOf("pullRequestId", "labelIds", "milestoneId"), input.keys)
        assertEquals("PR_7", input["pullRequestId"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, input["milestoneId"])
    }

    @Test
    fun `update branch and delete branch`() = runBlocking {
        val (http, api) = recording()
        api.updateBranch("PR_7", "abc", rebase = true)
        api.deleteRef("REF_1")
        val (update, delete) = http.requests
        assertEquals("REBASE", update.variables["updateMethod"]!!.jsonPrimitive.content)
        assertEquals("abc", update.variables["expectedHeadOid"]!!.jsonPrimitive.content)
        assertEquals("REF_1", delete.variables["refId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `teams of an organization, none for a user`() = runBlocking {
        val (_, org) = recording("""{"data":{"organization":{"teams":{"pageInfo":{"hasNextPage":false},"nodes":[{"id":"T_1","name":"Design","slug":"design"}]}}}}""")
        assertEquals(listOf("design"), org.teams("octo").map { it.slug })
        val (_, user) = recording("""{"data":{"organization":null},"errors":[{"type":"NOT_FOUND","message":"Could not resolve to an Organization"}]}""")
        assertEquals(emptyList<Any>(), user.teams("someone"))
    }

    @Test
    fun `one pull request's summary, for the status bar`() = runBlocking {
        val detail = kotlinx.serialization.json.Json.parseToJsonElement(fixture("pullRequestDetail.json"))
        val (http, api) = recording(detail.toString())
        assertEquals("Add dark mode", api.pullRequest(repo, 7).title)
        assertEquals(7, http.requests.single().variables["number"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `create info has the repository, default branch, templates and viewer`() = runBlocking {
        val (http, api) = recording("""{"data":{"viewer":{"login":"me"},"repository":{"id":"R_1","defaultBranchRef":{"name":"main"},
            "pullRequestTemplates":[{"filename":".github/pull_request_template.md","body":"## Summary"},{"filename":"docs/x.md","body":null}]}}}""")
        val info = api.createInfo(repo)
        assertEquals(PullRequestCreateInfo("R_1", "main",
            listOf(PullRequestTemplate(".github/pull_request_template.md", "## Summary"), PullRequestTemplate("docs/x.md", "")), "me"), info)
        assertEquals("hello", http.requests.single().variables["name"]!!.jsonPrimitive.content)
    }

    @Test
    fun `create sends the input and returns the new pull request`() = runBlocking {
        val node = kotlinx.serialization.json.Json.parseToJsonElement(fixture("pullRequestDetail.json"))
            .jsonObject["data"]!!.jsonObject["repository"]!!.jsonObject["pullRequest"]!!
        val (http, api) = recording("""{"data":{"createPullRequest":{"pullRequest":$node}}}""")
        val pr = api.create(NewPullRequest("R_1", "main", "me:dark-mode", "Add dark mode", "Closes #3", draft = true))
        assertEquals(7, pr.number)
        val input = http.requests.single().variables["input"]!!.jsonObject
        assertEquals("me:dark-mode", input["headRefName"]!!.jsonPrimitive.content)
        assertEquals("main", input["baseRefName"]!!.jsonPrimitive.content)
        assertEquals("R_1", input["repositoryId"]!!.jsonPrimitive.content)
        assertEquals("true", input["draft"]!!.jsonPrimitive.content)
    }
}

