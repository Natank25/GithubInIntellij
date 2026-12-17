package io.github.natank25.pullrequests.detail

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.pullrequests.detail.PullRequestDetailViewModelTest.Companion.detail
import io.github.natank25.pullrequests.detail.PullRequestStatus.Level

class PullRequestTabTest : BasePlatformTestCase() {
    // A fake host: opening the tab starts a load, which must not reach a real token or the network.
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    fun testOnePullRequestHasOneTabFile() {
        val files = project.service<PullRequestFiles>()
        val file = files.get(repo, 7)
        assertSame(file, files.get(repo, 7))
        assertNotSame(file, files.get(repo, 8))
        assertEquals("#7", PullRequestTabTitleProvider().getEditorTabTitle(project, file))
        file.pullRequest = detail(title = "A".repeat(50)).pullRequest
        assertEquals("#7 ${"A".repeat(40)}…", file.tabTitle)
    }

    fun testProviderCreatesTheTab() {
        val provider = PullRequestFileEditorProvider()
        val file = project.service<PullRequestFiles>().get(repo, 9)
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file)
        try {
            assertTrue(editor.component is PullRequestDetailPanel)
            assertSame(file, editor.file)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testMergeStatus() {
        fun level(d: io.github.natank25.api.model.PullRequestDetail) = PullRequestStatus.merge(d)?.level
        assertEquals(Level.OK, level(detail()))
        assertEquals(Level.ERROR, level(detail(mergeable = Mergeable.CONFLICTING)))
        assertEquals(Level.WARNING, level(detail(mergeStateStatus = "BEHIND")))
        assertEquals("This branch is out of date with main", PullRequestStatus.merge(detail(mergeStateStatus = "BEHIND"))?.text)
        assertEquals(Level.INFO, level(detail(isDraft = true, mergeable = Mergeable.CONFLICTING)))
        assertEquals(Level.INFO, level(detail(mergeStateStatus = null)))
        assertNull("nothing to merge once merged", PullRequestStatus.merge(detail(state = PullRequestState.MERGED)))
    }

    fun testMergeQueueStatus() {
        assertNull(PullRequestStatus.mergeQueue(null))
        val queue = io.github.natank25.api.model.MergeQueueInfo(enabled = false, inQueue = false, position = null, state = null)
        assertNull(PullRequestStatus.mergeQueue(queue))
        assertEquals("This branch uses a merge queue", PullRequestStatus.mergeQueue(queue.copy(enabled = true))?.text)
        val queued = PullRequestStatus.mergeQueue(queue.copy(enabled = true, inQueue = true, position = 2, state = "AWAITING_CHECKS"))
        assertEquals("In the merge queue, position 2: waiting for checks", queued?.text)
        assertEquals(Level.WARNING, queued?.level)
        assertEquals(Level.ERROR, PullRequestStatus.mergeQueue(queue.copy(enabled = true, inQueue = true, state = "UNMERGEABLE"))?.level)
    }

    fun testChecksSummary() {
        assertNull(PullRequestStatus.checks(emptyList()))
        val checks = listOf(
            Check("b", null, CheckState.SUCCESS, null), Check("a", null, CheckState.SUCCESS, null),
            Check("lint", null, CheckState.PENDING, null), Check("test", null, CheckState.FAILURE, null),
            Check("deploy", null, CheckState.NEUTRAL, null),
        )
        val line = PullRequestStatus.checks(checks)!!
        assertEquals("Checks: 1 failing, 1 pending, 2 successful, 1 skipped", line.text)
        assertEquals(Level.ERROR, line.level)
        assertEquals(listOf("test", "lint", "a", "b", "deploy"), PullRequestStatus.sortedChecks(checks).map { it.name })
        assertEquals(Level.WARNING, PullRequestStatus.checks(checks.filter { it.state != CheckState.FAILURE })!!.level)
    }
}
