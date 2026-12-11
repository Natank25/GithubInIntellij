package io.github.natank25.pullrequests.list

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.time.Instant

class PullRequestListPanelTest : BasePlatformTestCase() {
    fun testShowsNoRepositoryStateInAProjectWithoutGitHubRemotes() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val panel = PullRequestListPanel(project, scope)
            val expected = MyMessageBundle.message("list.no.repository")
            val deadline = System.currentTimeMillis() + 5_000
            while (panel.list.emptyText.text != expected && System.currentTimeMillis() < deadline) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(10)
            }
            assertEquals(expected, panel.list.emptyText.text)
            assertEquals(0, panel.list.model.size)
        } finally {
            scope.cancel()
        }
    }

    fun testToolWindowStripeTitleResolves() {
        assertEquals("GitHub Pull Requests", MyMessageBundle.message("toolwindow.stripe.GitHub_Pull_Requests"))
    }

    fun testDetailsLine() {
        val open = pullRequest(PullRequestState.OPEN, isDraft = false, ReviewDecision.APPROVED)
        val text = PullRequestCellRenderer.detailsText(open)
        assertTrue(text, text.startsWith("#7 opened "))
        assertTrue(text, text.endsWith(" by mona · contributor:dark-mode → main · Approved"))

        val draft = PullRequestCellRenderer.detailsText(open.copy(isDraft = true))
        assertTrue("a draft shows Draft instead of the review state: $draft", draft.endsWith(" · Draft"))

        val merged = PullRequestCellRenderer.detailsText(open.copy(state = PullRequestState.MERGED, mergedAt = Instant.parse("2026-11-05T10:00:00Z")))
        assertTrue(merged, merged.startsWith("#7 by mona was merged "))
        assertFalse("no review state once merged: $merged", merged.contains("Approved"))

        val ghost = PullRequestCellRenderer.detailsText(open.copy(author = null, state = PullRequestState.CLOSED))
        assertTrue(ghost, ghost.startsWith("#7 by ghost was closed "))
    }

    private fun pullRequest(state: PullRequestState, isDraft: Boolean, review: ReviewDecision?) = PullRequest(
        id = "PR_7", number = 7, title = "Add dark mode", state = state, isDraft = isDraft,
        url = "https://github.com/octo/hello/pull/7",
        author = io.github.natank25.api.model.Actor("mona", "https://avatars.example.invalid/m", "https://github.com/mona"),
        createdAt = Instant.parse("2026-11-01T10:00:00Z"), updatedAt = Instant.parse("2026-11-03T10:00:00Z"),
        closedAt = null, mergedAt = null, baseRefName = "main", headRefName = "dark-mode", headOwner = "contributor",
        labels = emptyList(), assignees = emptyList(), milestone = null, commentCount = 0,
        reviewDecision = review, checks = ChecksState.SUCCESS,
    )
}
