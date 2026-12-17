package io.github.natank25.issues.vcs

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.detail.IssueVirtualFile
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.checkout.PullRequestBranchLinks
import io.github.natank25.repo.GitHubRepoContext

/**
 * "Link to Branch 'name'": makes the issue the checked-out branch's issue (status bar, Current Issue window,
 * "Closes #N"); "Unlink from Branch 'name'" when it already is. In the issue list's menu and the issue tab's menu;
 * hidden without a branch or on a pull request's.
 */
class LinkIssueToBranchAction : DumbAwareAction() {
    init {
        templatePresentation.icon = AllIcons.Ide.Link
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val target = target(e)
        e.presentation.isVisible = target != null
        if (target == null) return
        val linked = e.project?.service<IssueBranches>()?.issueFor(target.repo, target.branch) == target.number
        e.presentation.icon = if (linked) AllIcons.Actions.Cancel else AllIcons.Ide.Link
        val key = if (linked) "issue.unlink.branch" else "issue.link.branch"
        e.presentation.setText(MyMessageBundle.message(key, target.branch), false)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = target(e) ?: return
        val branches = e.project?.service<IssueBranches>() ?: return
        if (branches.issueFor(target.repo, target.branch) == target.number) branches.forget(target.repo, target.branch)
        else branches.remember(target.repo, target.branch, target.number)
    }

    private data class Target(val repo: RepoCoordinates, val number: Int, val branch: String)

    private fun target(e: AnActionEvent): Target? {
        val project = e.project ?: return null
        val file = e.getData(CommonDataKeys.VIRTUAL_FILE) as? IssueVirtualFile
        val repo = e.getData(IssueDataKeys.REPO) ?: file?.repo ?: return null
        val number = e.getData(IssueDataKeys.ISSUE)?.number ?: file?.takeIf { it.repo == repo }?.number ?: return null
        val branch = project.service<GitHubRepoContext>().gitRepositoryFor(repo)?.currentBranchName ?: return null
        if (service<PullRequestBranchLinks>().pullRequestFor(repo, branch) != null) return null
        return Target(repo, number, branch)
    }
}
