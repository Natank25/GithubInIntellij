package io.github.natank25.pullrequests.edit

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.pullrequests.checkout.PullRequestCheckout
import io.github.natank25.pullrequests.list.PullRequestDataKeys
import io.github.natank25.ui.toUserMessage

/**
 * Base for actions that change the pull request from the data context (the list's selection or the open tab).
 * Shown only when [applies] to it; GitHub refuses what the viewer may not do, and that shows as a notification.
 */
abstract class PullRequestChangeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val pr = e.getData(PullRequestDataKeys.PULL_REQUEST)
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(IssueDataKeys.REPO) != null && pr != null && applies(pr)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        val pr = e.getData(PullRequestDataKeys.PULL_REQUEST) ?: return
        perform(e, repo, pr)
    }

    protected abstract fun applies(pr: PullRequest): Boolean

    protected open fun perform(e: AnActionEvent, repo: RepoCoordinates, pr: PullRequest) {
        PullRequestOperations.launch(e.project ?: return, pr.number) { change(this, repo, pr) }
    }

    protected open suspend fun change(repository: PullRequestsRepository, repo: RepoCoordinates, pr: PullRequest) = Unit

    /** The pull request's detail, loaded under a short modal progress; null (after an error dialog) on failure. */
    protected fun loadDetail(project: Project, repo: RepoCoordinates, pr: PullRequest): PullRequestDetail? = try {
        runWithModalProgressBlocking(project, MyMessageBundle.message("pr.merge.loading")) {
            project.service<PullRequestsRepository>().pullRequestDetail(repo, pr.number)
        }
    } catch (ex: GitHubApiException) {
        Messages.showErrorDialog(project, ex.error.toUserMessage(), MyMessageBundle.message("pr.change.failed", pr.number))
        null
    }
}

/** Loads the pull request's merge settings (a short modal progress), then shows the merge dialog. */
class MergePullRequestAction : PullRequestChangeAction() {
    init {
        templatePresentation.icon = AllIcons.Vcs.Merge
    }

    override fun applies(pr: PullRequest) = pr.state == PullRequestState.OPEN && !pr.isDraft

    override fun perform(e: AnActionEvent, repo: RepoCoordinates, pr: PullRequest) {
        val project = e.project ?: return
        val detail = loadDetail(project, repo, pr) ?: return
        if (!PullRequestAvailability.of(detail, repo).merge) {
            Messages.showInfoMessage(project, MyMessageBundle.message("pr.merge.unavailable"), MyMessageBundle.message("pr.merge.title", pr.number))
            return
        }
        PullRequestOperations.merge(project, repo, detail)
    }
}

/** Fetches the pull request's head and checks out its local branch (see `PullRequestCheckout`). */
class CheckoutPullRequestAction : PullRequestChangeAction() {
    init {
        templatePresentation.icon = AllIcons.Actions.CheckOut
    }

    override fun applies(pr: PullRequest) = true

    override fun perform(e: AnActionEvent, repo: RepoCoordinates, pr: PullRequest) {
        val project = e.project ?: return
        PullRequestCheckout.checkOut(project, repo, loadDetail(project, repo, pr) ?: return)
    }
}

/** Opens the pull request's branch in a Git worktree, as a new project window; hidden when Git is too old. */
class OpenPullRequestInWorktreeAction : PullRequestChangeAction() {
    override fun update(e: AnActionEvent) {
        super.update(e)
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        PullRequestCheckout.checkWorktreeSupport(project, repo)
        if (PullRequestCheckout.worktreesSupported == false) e.presentation.isEnabledAndVisible = false
    }

    override fun applies(pr: PullRequest) = true

    override fun perform(e: AnActionEvent, repo: RepoCoordinates, pr: PullRequest) {
        val project = e.project ?: return
        PullRequestCheckout.openInWorktree(project, repo, loadDetail(project, repo, pr) ?: return)
    }
}

class ClosePullRequestAction : PullRequestChangeAction() {
    override fun applies(pr: PullRequest) = pr.state == PullRequestState.OPEN
    override suspend fun change(repository: PullRequestsRepository, repo: RepoCoordinates, pr: PullRequest) = repository.setOpen(repo, pr, false)
}

class ReopenPullRequestAction : PullRequestChangeAction() {
    override fun applies(pr: PullRequest) = pr.state == PullRequestState.CLOSED
    override suspend fun change(repository: PullRequestsRepository, repo: RepoCoordinates, pr: PullRequest) = repository.setOpen(repo, pr, true)
}

class MarkReadyForReviewAction : PullRequestChangeAction() {
    override fun applies(pr: PullRequest) = pr.state == PullRequestState.OPEN && pr.isDraft
    override suspend fun change(repository: PullRequestsRepository, repo: RepoCoordinates, pr: PullRequest) = repository.setDraft(repo, pr, false)
}

class ConvertToDraftAction : PullRequestChangeAction() {
    override fun applies(pr: PullRequest) = pr.state == PullRequestState.OPEN && !pr.isDraft
    override suspend fun change(repository: PullRequestsRepository, repo: RepoCoordinates, pr: PullRequest) = repository.setDraft(repo, pr, true)
}
