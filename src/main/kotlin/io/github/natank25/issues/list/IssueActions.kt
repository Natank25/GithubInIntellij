package io.github.natank25.issues.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.issues.detail.IssueEditorOpener
import java.awt.datatransfer.StringSelection

object IssueDataKeys {
    /** The issue selected in an issue list or shown in an issue view. */
    @JvmField
    val ISSUE: DataKey<Issue> = DataKey.create("GHInPlace.Issue")

    /** The repository of the issue list or issue view the action runs in. */
    @JvmField
    val REPO: DataKey<RepoCoordinates> = DataKey.create("GHInPlace.Repository")
}

/** Base for actions on the selected issue: hidden when there is none. */
abstract class SelectedIssueAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(IssueDataKeys.ISSUE) != null
    }

    final override fun actionPerformed(e: AnActionEvent) {
        e.getData(IssueDataKeys.ISSUE)?.let { perform(e, it) }
    }

    protected abstract fun perform(e: AnActionEvent, issue: Issue)
}

/** Opens the selected issue in its editor tab, as a double-click or Enter in the list does. */
class OpenIssueAction : SelectedIssueAction() {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(IssueDataKeys.ISSUE) != null &&
            e.getData(IssueDataKeys.REPO) != null
    }

    override fun perform(e: AnActionEvent, issue: Issue) {
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        IssueEditorOpener.open(project, repo, issue.number)
    }
}

class OpenIssueInBrowserAction : SelectedIssueAction() {
    init {
        templatePresentation.icon = AllIcons.General.Web
    }

    override fun perform(e: AnActionEvent, issue: Issue) = BrowserUtil.browse(issue.url)
}

class CopyIssueLinkAction : SelectedIssueAction() {
    init {
        templatePresentation.icon = AllIcons.Actions.Copy
    }

    override fun perform(e: AnActionEvent, issue: Issue) = CopyPasteManager.getInstance().setContents(StringSelection(issue.url))
}
