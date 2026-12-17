package io.github.natank25.mywork

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.MyWork
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import io.github.natank25.api.model.WorkItem
import io.github.natank25.api.model.WorkSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.time.Instant
import javax.swing.tree.DefaultMutableTreeNode

class MyWorkPanelTest : BasePlatformTestCase() {
    private val server = GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql")
    private val hello = RepoCoordinates(server, "octo", "hello")
    private val tools = RepoCoordinates(server, "mona", "tools")
    private val updated = Instant.parse("2026-11-03T10:00:00Z")

    private val pr = PullRequest(
        id = "PR_7", number = 7, title = "Add dark mode", state = PullRequestState.OPEN, isDraft = false,
        url = "https://example.invalid/octo/hello/pull/7", author = Actor("mona", "", ""),
        createdAt = updated, updatedAt = updated, closedAt = null, mergedAt = null, baseRefName = "main", headRefName = "dark",
        headOwner = null, labels = emptyList(), assignees = emptyList(), milestone = null, commentCount = 0,
        reviewDecision = ReviewDecision.APPROVED, checks = ChecksState.FAILURE,
    )
    private val issue = Issue(
        id = "I_3", number = 3, title = "Crash", state = IssueState.OPEN, stateReason = null, url = "https://example.invalid/mona/tools/issues/3",
        author = null, createdAt = updated, updatedAt = updated, closedAt = null, labels = emptyList(), assignees = emptyList(),
        milestone = null, commentCount = 0,
    )

    fun testSectionsItemsAndSelection() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val work = MyWork(
                WorkSection(listOf(WorkItem.PullRequestItem(hello, pr)), 73),
                WorkSection(emptyList(), 0),
                WorkSection(listOf(WorkItem.IssueItem(tools, issue)), 1),
            )
            val model = MyWorkViewModel(scope) { work }
            val panel = MyWorkPanel(project, scope, model)
            model.setServer(server)
            val deadline = System.currentTimeMillis() + 5_000
            while (panel.tree.rowCount < 6 && System.currentTimeMillis() < deadline) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(10)
            }
            val rows = (0..<panel.tree.rowCount).map { (panel.tree.getPathForRow(it).lastPathComponent as DefaultMutableTreeNode).userObject }
            assertEquals(6, rows.size)
            assertEquals("Header(section=REVIEW_REQUESTS, shown=1, total=73)", rows[0].toString())
            assertEquals(WorkItem.PullRequestItem(hello, pr), rows[1])
            assertEquals("Empty(section=AUTHORED)", rows[3].toString())
            assertEquals(WorkItem.IssueItem(tools, issue), rows[5])
        } finally {
            scope.cancel()
        }
    }

    fun testTexts() {
        assertEquals("3", MyWorkPanel.countText(3, 3))
        assertEquals("50 of 73", MyWorkPanel.countText(50, 73))
        val details = MyWorkPanel.detailsText(WorkItem.PullRequestItem(hello, pr))
        assertTrue(details, details.startsWith("octo/hello#7 · updated "))
        assertTrue(details, details.endsWith(" · by mona · Approved · " + MyMessageBundle.message("pr.checks.failure")))
        assertTrue(MyWorkPanel.detailsText(WorkItem.IssueItem(tools, issue)).startsWith("mona/tools#3 · updated "))
        assertEquals("GitHub My Work", MyMessageBundle.message("toolwindow.stripe.GitHub_My_Work"))
    }
}
