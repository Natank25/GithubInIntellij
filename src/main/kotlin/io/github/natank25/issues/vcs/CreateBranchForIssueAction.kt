package io.github.natank25.issues.vcs

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import git4idea.branch.GitBrancher
import git4idea.repo.GitRepository
import git4idea.validators.GitRefNameValidator
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubIssuesSettings
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Creates and checks out a branch named after the issue, remembers the link, and links it on GitHub. */
class CreateBranchForIssueAction : DumbAwareAction() {
    init {
        templatePresentation.icon = AllIcons.Vcs.Branch
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(IssueDataKeys.ISSUE) != null && e.getData(IssueDataKeys.REPO) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val issue = e.getData(IssueDataKeys.ISSUE) ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        val gitRepository = project.service<GitHubRepoContext>().gitRepositoryFor(repo)
        if (gitRepository == null) {
            Messages.showErrorDialog(project, MyMessageBundle.message("issue.branch.no.git", repo.fullName), MyMessageBundle.message("issue.branch.title", issue.number))
            return
        }
        val settings = service<GitHubIssuesSettings>()
        val pattern = settings.branchNamePattern
        if (!BranchNaming.needsType(pattern)) {
            createBranch(project, issue, repo, gitRepository, BranchNaming.branchName(pattern, BranchNameValues.of(issue, repo)))
            return
        }
        project.service<PluginScope>().scope.launch {
            // Without the type (no issue types on this server, or the request failed) `{type}` is left out.
            val type = try {
                project.service<IssuesRepository>().issueType(repo, issue.number)
            } catch (_: GitHubApiException) {
                null
            }
            withContext(Dispatchers.EDT) {
                createBranch(project, issue, repo, gitRepository, BranchNaming.branchName(pattern, BranchNameValues.of(issue, repo, type)))
            }
        }
    }

    private fun createBranch(project: Project, issue: Issue, repo: RepoCoordinates, gitRepository: GitRepository, proposed: String) {
        val settings = service<GitHubIssuesSettings>()
        val name = Messages.showInputDialog(project, MyMessageBundle.message("issue.branch.prompt"),
            MyMessageBundle.message("issue.branch.title", issue.number), null, proposed, BranchNameValidator(gitRepository))?.trim() ?: return
        val oid = gitRepository.currentRevision

        GitBrancher.getInstance(project).checkoutNewBranch(name, listOf(gitRepository))
        project.service<IssueBranches>().remember(repo, name, issue.number)

        if (settings.state.linkBranchOnGitHub && oid != null) {
            project.service<PluginScope>().scope.launch {
                try {
                    project.service<IssuesRepository>().createLinkedBranch(repo, issue, name, oid)
                } catch (ex: GitHubApiException) {
                    withContext(Dispatchers.EDT) {
                        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
                            .createNotification(
                                MyMessageBundle.message("issue.branch.not.linked.title", name),
                                MyMessageBundle.message("issue.branch.not.linked.text", ex.error.toUserMessage(), issue.number),
                                NotificationType.WARNING,
                            ).notify(project)
                    }
                }
            }
        }
    }

    private class BranchNameValidator(private val repository: GitRepository) : InputValidatorEx {
        override fun getErrorText(inputString: String): String? {
            val name = inputString.trim()
            return when {
                name.isEmpty() || !GitRefNameValidator.getInstance().checkInput(name) -> MyMessageBundle.message("issue.branch.invalid")
                repository.branches.findLocalBranch(name) != null -> MyMessageBundle.message("issue.branch.exists", name)
                else -> null
            }
        }

        override fun checkInput(inputString: String) = getErrorText(inputString) == null
        override fun canClose(inputString: String) = checkInput(inputString)
    }
}
