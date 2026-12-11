package io.github.natank25.issues.edit

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.ui.Messages
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The repository an action works on: the one of the UI it was invoked from, else the project's selected one. */
private fun AnActionEvent.repository(): RepoCoordinates? =
    getData(IssueDataKeys.REPO) ?: project?.service<GitHubRepoContext>()?.selected?.value

class CreateIssueAction : DumbAwareAction() {
    init {
        templatePresentation.icon = AllIcons.General.Add
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.repository() != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = e.repository() ?: return
        val repository = project.service<IssuesRepository>()
        val model = try {
            runWithModalProgressBlocking(project, MyMessageBundle.message("issue.create.loading")) {
                coroutineScope {
                    val labels = async { repository.labels(repo) }
                    val users = async { repository.assignableUsers(repo) }
                    val milestones = async { repository.openMilestones(repo) }
                    val templates = async { repository.issueTemplates(repo) }
                    IssueFormModel(labels.await(), users.await(), milestones.await(), templates.await())
                }
            }
        } catch (ex: GitHubApiException) {
            Messages.showErrorDialog(project, ex.error.toUserMessage(), MyMessageBundle.message("issue.create.failed"))
            return
        }
        // Not modal, so show() returns at once; the dialog opens the issue's tab once GitHub has created it.
        CreateIssueDialog(project, repo, model) { IssueEditorOpener.open(project, repo, it.number) }.show()
    }
}

/** Closes or reopens the issue from the data context, in the background; failures show a notification. */
abstract class IssueStateAction(private val showFor: IssueState) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val issue = e.getData(IssueDataKeys.ISSUE)
        e.presentation.isEnabledAndVisible = issue != null && issue.state == showFor && e.repository() != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val issue = e.getData(IssueDataKeys.ISSUE) ?: return
        val repo = e.repository() ?: return
        project.service<PluginScope>().scope.launch {
            try {
                change(project.service(), repo, issue)
            } catch (ex: GitHubApiException) {
                withContext(Dispatchers.EDT) {
                    notifyFailure(project, MyMessageBundle.message("issue.change.failed", issue.number), ex.error)
                }
            }
        }
    }

    protected abstract suspend fun change(repository: IssuesRepository, repo: RepoCoordinates, issue: Issue)
}

class CloseIssueAction : IssueStateAction(IssueState.OPEN) {
    init {
        templatePresentation.icon = AllIcons.Actions.Checked
    }

    override suspend fun change(repository: IssuesRepository, repo: RepoCoordinates, issue: Issue) {
        repository.closeIssue(repo, issue, CloseReason.COMPLETED)
    }
}

class CloseIssueNotPlannedAction : IssueStateAction(IssueState.OPEN) {
    override suspend fun change(repository: IssuesRepository, repo: RepoCoordinates, issue: Issue) {
        repository.closeIssue(repo, issue, CloseReason.NOT_PLANNED)
    }
}

class ReopenIssueAction : IssueStateAction(IssueState.CLOSED) {
    override suspend fun change(repository: IssuesRepository, repo: RepoCoordinates, issue: Issue) {
        repository.reopenIssue(repo, issue)
    }
}
