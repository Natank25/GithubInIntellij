package io.github.natank25.ui

import com.intellij.ide.FileIconProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import io.github.natank25.issues.detail.IssueVirtualFile
import io.github.natank25.pullrequests.detail.PullRequestVirtualFile
import javax.swing.Icon

/**
 * Editor tab icons: the issue or pull request icon for its state (open, closed, not planned, draft, merged), or
 * the open one until the tab has loaded it. The tabs refresh it with `updateFilePresentation` after each load.
 */
class TabIconProvider : FileIconProvider, DumbAware {
    override fun getIcon(file: VirtualFile, flags: Int, project: Project?): Icon? = when (file) {
        is IssueVirtualFile -> file.issue?.let(GHInPlaceIcons::forIssue) ?: GHInPlaceIcons.IssueOpen
        is PullRequestVirtualFile -> file.pullRequest?.let { GHInPlaceIcons.forPullRequest(it.state, it.isDraft) } ?: GHInPlaceIcons.PullRequestOpen
        else -> null
    }
}
