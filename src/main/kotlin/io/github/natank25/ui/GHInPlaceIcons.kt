package io.github.natank25.ui

import com.intellij.openapi.util.IconLoader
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

    fun forIssue(issue: Issue): Icon = when {
        issue.state == IssueState.OPEN -> IssueOpen
        issue.stateReason == IssueStateReason.NOT_PLANNED || issue.stateReason == IssueStateReason.DUPLICATE -> IssueNotPlanned
        else -> IssueClosed
    }
}
