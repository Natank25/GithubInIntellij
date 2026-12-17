package io.github.natank25.projects

import io.github.natank25.ui.GHInPlaceIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.PlatformDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.util.ui.ColorIcon
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.projects.board.BoardState
import io.github.natank25.projects.board.ItemSearch
import io.github.natank25.projects.board.toColor
import io.github.natank25.pullrequests.list.PullRequestDataKeys
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.swing.JComponent

/**
 * "Add to GitHub Project…" on an issue or pull request (the lists' menus and their tabs; "GitHub" since a bare
 * "project" reads as the IDE's): pick one of the repository's GitHub Projects, the board's last one first, then a
 * value for its columns field ("Status of #12 in Roadmap"), or none.
 */
class AddToProjectAction : DumbAwareAction() {
    init {
        templatePresentation.icon = GHInPlaceIcons.ProjectBoard
    }

    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(IssueDataKeys.REPO) != null && target(e) != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        val (contentId, label) = target(e) ?: return
        val owner = e.getData(PlatformDataKeys.CONTEXT_COMPONENT) as? JComponent ?: return
        val at = JBPopupFactory.getInstance().guessBestPopupLocation(e.dataContext)
        val repository = project.service<ProjectsRepository>()
        project.service<PluginScope>().scope.launch(Dispatchers.EDT) {
            val projects = try {
                ItemSearch.orderedProjects(repository.projects(repo), repository.rememberedProject(repo))
            } catch (error: GitHubApiException) {
                notifyFailure(project, MyMessageBundle.message("board.add.failed"), error.error)
                return@launch
            }
            if (projects.isEmpty()) {
                notify(project, MyMessageBundle.message("board.no.projects", repo.fullName), NotificationType.INFORMATION)
                return@launch
            }
            ChooserPopups.singleSelect(owner, MyMessageBundle.message("board.add.to.project.title", label), projects,
                { plainForSwing(it.title) }, { GHInPlaceIcons.ProjectBoard }, at = at) {
                chooseValue(project, repo, it, contentId, label, owner, at)
            }
        }
    }

    /** A column's option, wrapped since the chooser lists no nulls; null: no value. */
    private data class Choice(val option: ProjectOption?)

    private fun chooseValue(project: Project, repo: RepoCoordinates, target: ProjectSummary, contentId: String, label: String, owner: JComponent, at: RelativePoint) {
        val repository = project.service<ProjectsRepository>()
        project.service<PluginScope>().scope.launch(Dispatchers.EDT) {
            val field = try {
                BoardState.defaultColumnField(repository.fields(repo.server, target.id))
            } catch (error: GitHubApiException) {
                notifyFailure(project, MyMessageBundle.message("board.add.failed"), error.error)
                return@launch
            }
            if (field == null) {
                add(project, repo, target, contentId, label, null)
                return@launch
            }
            val choices = field.options.map { Choice(it) } + Choice(null)
            ChooserPopups.singleSelect(
                owner,
                MyMessageBundle.message("board.add.to.project.value", plainForSwing(field.name), label, plainForSwing(target.title)),
                choices,
                { choice -> choice.option?.name?.let(::plainForSwing) ?: MyMessageBundle.message("board.column.none", field.name) },
                { choice -> choice.option?.let { ColorIcon(10, it.color.toColor()) } },
                at = at,
            ) { choice -> add(project, repo, target, contentId, label, choice.option?.let { field.id to it.id }) }
        }
    }

    private fun add(project: Project, repo: RepoCoordinates, target: ProjectSummary, contentId: String, label: String, value: Pair<String, String>?) {
        val repository = project.service<ProjectsRepository>()
        project.service<PluginScope>().scope.launch {
            try {
                val item = repository.addItem(repo.server, target.id, contentId)
                value?.let { (fieldId, optionId) -> repository.setValue(repo.server, target.id, item.id, fieldId, FieldValue.SingleSelect(optionId)) }
                launch(Dispatchers.EDT) {
                    project.messageBus.syncPublisher(ProjectItemsChangedListener.TOPIC).itemsChanged(target.id)
                    notify(project, MyMessageBundle.message("board.add.to.project.done", label, plainForSwing(target.title)), NotificationType.INFORMATION)
                }
            } catch (error: GitHubApiException) {
                launch(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("board.add.failed"), error.error) }
            }
        }
    }

    private fun notify(project: Project, text: String, type: NotificationType) {
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(text, type).notify(project)
    }

    /** The node id and "#N" of the issue or pull request the action is for. */
    private fun target(e: AnActionEvent): Pair<String, String>? {
        e.getData(IssueDataKeys.ISSUE)?.let { return it.id to "#${it.number}" }
        e.getData(PullRequestDataKeys.PULL_REQUEST)?.let { return it.id to "#${it.number}" }
        return null
    }
}
