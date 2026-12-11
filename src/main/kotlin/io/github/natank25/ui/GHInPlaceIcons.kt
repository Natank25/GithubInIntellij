package io.github.natank25.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.IconLoader
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import javax.swing.Icon

object GHInPlaceIcons {
    private fun load(path: String): Icon = IconLoader.getIcon(path, GHInPlaceIcons::class.java.classLoader)

    @JvmField val IssueOpen = load("/icons/issueOpen.svg")
    @JvmField val IssueClosed = load("/icons/issueClosed.svg")
    @JvmField val IssueNotPlanned = load("/icons/issueNotPlanned.svg")
    @JvmField val Comment = load("/icons/comment.svg")
    @JvmField val ProjectBoard = load("/icons/projectBoard.svg")
    @JvmField val PullRequestOpen = load("/icons/prOpen.svg")
    @JvmField val PullRequestDraft = load("/icons/prDraft.svg")
    @JvmField val PullRequestMerged = load("/icons/prMerged.svg")
    @JvmField val PullRequestClosed = load("/icons/prClosed.svg")

    fun forPullRequest(state: PullRequestState, isDraft: Boolean): Icon = when (state) {
        PullRequestState.OPEN -> if (isDraft) PullRequestDraft else PullRequestOpen
        PullRequestState.MERGED -> PullRequestMerged
        PullRequestState.CLOSED -> PullRequestClosed
    }

    /** The head commit's combined check state as a colored dot; null when there are no checks. */
    fun forChecks(state: ChecksState?): Icon? = when (state) {
        ChecksState.SUCCESS -> AllIcons.RunConfigurations.TestState.Green2
        ChecksState.FAILURE -> AllIcons.RunConfigurations.TestState.Red2
        ChecksState.PENDING -> AllIcons.RunConfigurations.TestState.Yellow2
        null -> null
    }

    fun forIssue(issue: Issue): Icon = when {
        issue.state == IssueState.OPEN -> IssueOpen
        issue.stateReason == IssueStateReason.NOT_PLANNED || issue.stateReason == IssueStateReason.DUPLICATE -> IssueNotPlanned
        else -> IssueClosed
    }
}
