package io.github.natank25.pullrequests.edit

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.HeadRepository
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.RepositoryMergeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class PullRequestOptionsTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private val pr = PullRequest(
        id = "PR_7", number = 7, title = "Add dark mode", state = PullRequestState.OPEN, isDraft = false, url = "u",
        author = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, closedAt = null, mergedAt = null,
        baseRefName = "main", headRefName = "dark-mode", headOwner = null, labels = emptyList(), assignees = emptyList(),
        milestone = null, commentCount = 0, reviewDecision = null, checks = null,
    )

    private fun detail(
        pr: PullRequest = this.pr,
        permission: String? = "WRITE",
        methods: Set<MergeMethod> = setOf(MergeMethod.MERGE),
        canUpdate: Boolean = true,
        mergeable: Mergeable = Mergeable.MERGEABLE,
        status: String? = "CLEAN",
        headRepo: String = "octo/hello",
        headRefId: String? = "REF",
    ) = PullRequestDetail(
        pullRequest = pr, body = "", bodyLastEditedAt = null, viewerCanUpdate = canUpdate, viewerIsAuthor = false,
        headRefOid = "abc", baseRefOid = "def", commitCount = 1, mergeable = mergeable, mergeStateStatus = status,
        reviewers = emptyList(), closingIssues = emptyList(), checks = emptyList(), timeline = emptyList(),
        headRefId = headRefId, headRepository = HeadRepository(headRepo, "", ""),
        repositorySettings = RepositoryMergeSettings(methods, null, false, permission),
    )

    @Test
    fun `methods keep GitHub's order and only the allowed ones`() {
        assertEquals(listOf(MergeMethod.SQUASH, MergeMethod.REBASE),
            MergeOptions.methods(RepositoryMergeSettings(setOf(MergeMethod.REBASE, MergeMethod.SQUASH))))
    }

    @Test
    fun `the remembered method wins if allowed, then GitHub's default, then the first`() {
        val available = listOf(MergeMethod.MERGE, MergeMethod.SQUASH)
        assertEquals(MergeMethod.SQUASH, MergeOptions.initial(available, MergeMethod.SQUASH, MergeMethod.MERGE))
        assertEquals(MergeMethod.MERGE, MergeOptions.initial(available, MergeMethod.REBASE, MergeMethod.MERGE))
        assertEquals(MergeMethod.MERGE, MergeOptions.initial(available, null, MergeMethod.REBASE))
        assertNull(MergeOptions.initial(emptyList(), MergeMethod.MERGE, null))
    }

    @Test
    fun `default titles as GitHub writes them`() {
        assertEquals("Merge pull request #7 from octo/dark-mode", MergeOptions.defaultTitle(MergeMethod.MERGE, pr, repo, null))
        assertEquals("Merge pull request #7 from fork/dark-mode", MergeOptions.defaultTitle(MergeMethod.MERGE, pr, repo, "fork"))
        assertEquals("Add dark mode (#7)", MergeOptions.defaultTitle(MergeMethod.SQUASH, pr, repo, null))
        assertNull(MergeOptions.defaultTitle(MergeMethod.REBASE, pr, repo, null))
    }

    @Test
    fun `merge needs write access, an allowed method, no conflicts and no draft`() {
        assertTrue(PullRequestAvailability.of(detail(), repo).merge)
        assertFalse(PullRequestAvailability.of(detail(permission = "TRIAGE"), repo).merge)
        assertFalse(PullRequestAvailability.of(detail(methods = emptySet()), repo).merge)
        assertFalse(PullRequestAvailability.of(detail(mergeable = Mergeable.CONFLICTING), repo).merge)
        val draft = PullRequestAvailability.of(detail(pr = pr.copy(isDraft = true)), repo)
        assertFalse(draft.merge)
        assertTrue(draft.markReady)
        assertFalse(draft.convertToDraft)
    }

    @Test
    fun `update branch only when behind, close and reopen by state`() {
        assertTrue(PullRequestAvailability.of(detail(status = "BEHIND"), repo).updateBranch)
        assertFalse(PullRequestAvailability.of(detail(), repo).updateBranch)
        val open = PullRequestAvailability.of(detail(), repo)
        assertTrue(open.close)
        assertFalse(open.reopen)
        val closed = PullRequestAvailability.of(detail(pr = pr.copy(state = PullRequestState.CLOSED)), repo)
        assertTrue(closed.reopen)
        assertFalse(closed.close)
        assertFalse(PullRequestAvailability.of(detail(canUpdate = false), repo).close)
    }

    @Test
    fun `delete branch after merging, only for this repository's branch while it exists`() {
        val merged = pr.copy(state = PullRequestState.MERGED)
        assertTrue(PullRequestAvailability.of(detail(pr = merged), repo).deleteBranch)
        assertFalse(PullRequestAvailability.of(detail(), repo).deleteBranch)
        assertFalse(PullRequestAvailability.of(detail(pr = merged, headRepo = "fork/hello"), repo).deleteBranch)
        assertFalse(PullRequestAvailability.of(detail(pr = merged, headRefId = null), repo).deleteBranch)
    }

    @Test
    fun `metadata edits need triage`() {
        assertTrue(PullRequestAvailability.of(detail(permission = "TRIAGE"), repo).editMetadata)
        assertFalse(PullRequestAvailability.of(detail(permission = "READ"), repo).editMetadata)
        assertFalse(PullRequestAvailability.of(detail(permission = null), repo).editMetadata)
    }

    @Test
    fun `the merge queue replaces Merge, and its members can leave it`() {
        val queue = io.github.natank25.api.model.MergeQueueInfo(enabled = true, inQueue = false, position = null, state = null)
        assertEquals(QueueAction.ENQUEUE, PullRequestAvailability.queueAction(detail(), repo, queue))
        assertNull(PullRequestAvailability.queueAction(detail(mergeable = Mergeable.CONFLICTING), repo, queue))
        assertNull(PullRequestAvailability.queueAction(detail(), repo, queue.copy(enabled = false)))
        assertNull(PullRequestAvailability.queueAction(detail(), repo, null))
        val queued = queue.copy(inQueue = true, position = 2, state = "QUEUED")
        assertEquals(QueueAction.DEQUEUE, PullRequestAvailability.queueAction(detail(), repo, queued))
        assertNull(PullRequestAvailability.queueAction(detail(permission = "READ"), repo, queued))
        assertNull(PullRequestAvailability.queueAction(detail(pr = pr.copy(state = PullRequestState.MERGED)), repo, queued))
    }
}
