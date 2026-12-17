package io.github.natank25.pullrequests.checkout

import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.platform.ide.progress.withBackgroundProgress
import git4idea.branch.GitBrancher
import git4idea.repo.GitRepository
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.pullrequests.edit.PullRequestAvailability
import io.github.natank25.pullrequests.review.GitCliRunner
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubIssuesSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.annotations.Nls
import java.nio.file.Path

/**
 * "Check Out" and "Open in Worktree" for a pull request: fetch its head, pick the local branch ([CheckoutPlans]),
 * remember that the branch belongs to the pull request ([PullRequestBranchLinks]), then check it out with the IDE's
 * Git (which handles local changes) or add a worktree for it and open that as a project. Call from the EDT.
 */
object PullRequestCheckout {
    /** Whether this machine's Git can make worktrees; null until checked. */
    @Volatile
    var worktreesSupported: Boolean? = null
        private set

    fun checkOut(project: Project, repo: RepoCoordinates, detail: PullRequestDetail) {
        val (gitRepo, steps, plan) = prepare(project, repo, detail) ?: return
        val number = detail.pullRequest.number
        project.service<PluginScope>().scope.launch {
            withBackgroundProgress(project, MyMessageBundle.message("pr.checkout.progress", number)) {
                steps.fetch(plan)?.let { error ->
                    notify(project, MyMessageBundle.message("pr.checkout.failed", number), error, NotificationType.ERROR)
                    return@withBackgroundProgress
                }
                val isCurrent = gitRepo.currentBranchName == plan.branch
                if (!steps.fastForward(plan, isCurrent)) {
                    notify(project, MyMessageBundle.message("pr.checkout.not.updated.title", plan.branch),
                        MyMessageBundle.message("pr.checkout.not.updated", plan.branch), NotificationType.WARNING)
                }
                service<PullRequestBranchLinks>().remember(repo, plan.branch, number)
                gitRepo.update()
                if (isCurrent) return@withBackgroundProgress
                withContext(Dispatchers.EDT) {
                    val brancher = GitBrancher.getInstance(project)
                    if (plan.existing) brancher.checkout(plan.branch, false, listOf(gitRepo), null)
                    else brancher.checkoutNewBranchStartingFrom(plan.branch, plan.startPoint, listOf(gitRepo), null)
                }
            }
        }
    }

    fun openInWorktree(project: Project, repo: RepoCoordinates, detail: PullRequestDetail) {
        val (_, steps, plan) = prepare(project, repo, detail) ?: return
        val number = detail.pullRequest.number
        val dir = Worktrees.directory(Path.of(PathManager.getSystemPath()), repo, number)
        project.service<PluginScope>().scope.launch {
            val result = withBackgroundProgress(project, MyMessageBundle.message("pr.worktree.progress", number)) {
                if (!steps.worktreesSupported()) {
                    worktreesSupported = false
                    return@withBackgroundProgress CheckoutSteps.WorktreeResult.Failed(MyMessageBundle.message("pr.worktree.unsupported"))
                }
                steps.fetch(plan)?.let { return@withBackgroundProgress CheckoutSteps.WorktreeResult.Failed(it) }
                steps.worktree(plan, dir.toString())
            }
            val path = when (result) {
                is CheckoutSteps.WorktreeResult.Failed -> {
                    notify(project, MyMessageBundle.message("pr.worktree.failed", number), result.message, NotificationType.ERROR)
                    return@launch
                }
                is CheckoutSteps.WorktreeResult.Existing -> result.path
                is CheckoutSteps.WorktreeResult.Created -> {
                    if (!result.fastForwarded) notify(project, MyMessageBundle.message("pr.checkout.not.updated.title", plan.branch),
                        MyMessageBundle.message("pr.checkout.not.updated", plan.branch), NotificationType.WARNING)
                    result.path
                }
            }
            service<PullRequestBranchLinks>().remember(repo, plan.branch, number)
            withContext(Dispatchers.EDT) { ProjectUtil.openOrImport(Path.of(path), null, true) }
        }
    }

    /** Checks once, in the background, whether Git can make worktrees, so "Open in Worktree" can hide itself. */
    fun checkWorktreeSupport(project: Project, repo: RepoCoordinates) {
        if (worktreesSupported != null) return
        val (gitRepo, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo) ?: return
        worktreesSupported = true
        project.service<PluginScope>().scope.launch {
            worktreesSupported = CheckoutSteps(GitCliRunner(project, gitRepo, remote)).worktreesSupported()
        }
    }

    private data class Prepared(val gitRepo: GitRepository, val steps: CheckoutSteps, val plan: CheckoutPlan)

    private fun prepare(project: Project, repo: RepoCoordinates, detail: PullRequestDetail): Prepared? {
        val number = detail.pullRequest.number
        val (gitRepo, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo) ?: run {
            notify(project, MyMessageBundle.message("pr.checkout.failed", number), MyMessageBundle.message("pr.checkout.no.clone"), NotificationType.ERROR)
            return null
        }
        val head = PullRequestHead(number, detail.pullRequest.headRefName, detail.headRefOid,
            PullRequestAvailability.isSameRepository(detail, repo))
        val branches = gitRepo.branches.localBranches.associate { local ->
            local.name to gitRepo.getBranchTrackInfo(local.name)?.remoteBranch?.nameForLocalOperations
        }
        val plan = CheckoutPlans.plan(head, remote.name, branches, service<GitHubIssuesSettings>().pullRequestBranchPattern)
        return Prepared(gitRepo, CheckoutSteps(GitCliRunner(project, gitRepo, remote)), plan)
    }

    /** [content] may be git's error output, so it is escaped: notifications render HTML. */
    private fun notify(project: Project, @Nls title: String, @Nls content: String, type: NotificationType) {
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(StringUtil.escapeXmlEntities(title), StringUtil.escapeXmlEntities(content), type)
            .notify(project)
    }
}
