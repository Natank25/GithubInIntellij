package io.github.natank25.ui

import com.intellij.openapi.components.service
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.issues.detail.IssueFiles
import io.github.natank25.pullrequests.detail.PullRequestDetailViewModelTest.Companion.detail
import io.github.natank25.pullrequests.detail.PullRequestFiles
import java.time.Instant

class TabIconProviderTest : BasePlatformTestCase() {
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")
    private val provider = TabIconProvider()

    fun testIssueTabsShowTheIssueStateIcon() {
        val file = project.service<IssueFiles>().get(repo, 3)
        assertSame(GHInPlaceIcons.IssueOpen, provider.getIcon(file, 0, project))
        file.issue = issue(IssueState.CLOSED, IssueStateReason.COMPLETED)
        assertSame(GHInPlaceIcons.IssueClosed, provider.getIcon(file, 0, project))
        file.issue = issue(IssueState.CLOSED, IssueStateReason.NOT_PLANNED)
        assertSame(GHInPlaceIcons.IssueNotPlanned, provider.getIcon(file, 0, project))
    }

    fun testPullRequestTabsShowThePullRequestStateIcon() {
        val file = project.service<PullRequestFiles>().get(repo, 7)
        assertSame(GHInPlaceIcons.PullRequestOpen, provider.getIcon(file, 0, project))
        file.pullRequest = detail(isDraft = true).pullRequest
        assertSame(GHInPlaceIcons.PullRequestDraft, provider.getIcon(file, 0, project))
        file.pullRequest = detail(state = PullRequestState.MERGED).pullRequest
        assertSame(GHInPlaceIcons.PullRequestMerged, provider.getIcon(file, 0, project))
        file.pullRequest = detail(state = PullRequestState.CLOSED).pullRequest
        assertSame(GHInPlaceIcons.PullRequestClosed, provider.getIcon(file, 0, project))
    }

    fun testOtherFilesKeepTheirIcons() {
        assertNull(provider.getIcon(LightVirtualFile("a.txt"), 0, project))
    }

    private fun issue(state: IssueState, reason: IssueStateReason?) = Issue(
        id = "I_3", number = 3, title = "Bug", state = state, stateReason = reason, url = "https://example.invalid/octo/hello/issues/3",
        author = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, closedAt = null,
        labels = emptyList(), assignees = emptyList(), milestone = null, commentCount = 0,
    )
}
