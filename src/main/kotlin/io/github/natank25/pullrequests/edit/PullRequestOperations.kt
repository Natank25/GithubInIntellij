package io.github.natank25.pullrequests.edit

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.ui.notifyFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Changes to a pull request shared by its tab and the registered actions. Call from the EDT. */
object PullRequestOperations {
    /** Runs [change] in the background; a failure shows a notification. The repository notifies open views. */
    fun launch(project: Project, number: Int, change: suspend PullRequestsRepository.() -> Unit) {
        project.service<PluginScope>().scope.launch {
            try {
                project.service<PullRequestsRepository>().change()
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("pr.change.failed", number), e.error) }
            }
        }
    }

    /** Shows the merge dialog, then merges and, if asked, deletes the head branch. */
    fun merge(project: Project, repo: RepoCoordinates, detail: PullRequestDetail) {
        val dialog = MergeDialog(project, repo, detail)
        if (!dialog.showAndGet()) return
        val pr = detail.pullRequest
        launch(project, pr.number) {
            merge(repo, pr, dialog.request)
            val refId = detail.headRefId
            if (dialog.deleteBranch && refId != null) deleteBranch(repo, pr.number, refId)
        }
    }

    fun deleteBranch(project: Project, repo: RepoCoordinates, detail: PullRequestDetail) {
        val refId = detail.headRefId ?: return
        val pr = detail.pullRequest
        val confirmed = MessageDialogBuilder.yesNo(
            MyMessageBundle.message("pr.delete.branch.title"),
            MyMessageBundle.message("pr.delete.branch.question", pr.headRefName),
        ).ask(project)
        if (confirmed) launch(project, pr.number) { deleteBranch(repo, pr.number, refId) }
    }

    fun updateBranch(project: Project, repo: RepoCoordinates, detail: PullRequestDetail, rebase: Boolean) {
        val pr = detail.pullRequest
        launch(project, pr.number) { updateBranch(repo, pr, detail.headRefOid, rebase) }
    }
}
