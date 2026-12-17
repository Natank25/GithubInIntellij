package io.github.natank25.pullrequests.list

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataKey
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.DumbAwareAction
import io.github.natank25.api.model.PullRequest
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import java.awt.datatransfer.StringSelection

object PullRequestDataKeys {
    /** The pull request selected in a pull request list or shown in a pull request view. */
    @JvmField
    val PULL_REQUEST: DataKey<PullRequest> = DataKey.create("GHInPlace.PullRequest")
}

/** Base for actions on the selected pull request: hidden when there is none. */
abstract class SelectedPullRequestAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.getData(PullRequestDataKeys.PULL_REQUEST) != null
    }

    final override fun actionPerformed(e: AnActionEvent) {
        e.getData(PullRequestDataKeys.PULL_REQUEST)?.let { perform(e, it) }
    }

    protected abstract fun perform(e: AnActionEvent, pullRequest: PullRequest)
}

/** Opens the selected pull request in its editor tab, as a double-click or Enter in the list does. */
class OpenPullRequestAction : SelectedPullRequestAction() {
    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = e.project != null && e.getData(PullRequestDataKeys.PULL_REQUEST) != null &&
            e.getData(IssueDataKeys.REPO) != null
    }

    override fun perform(e: AnActionEvent, pullRequest: PullRequest) {
        val project = e.project ?: return
        val repo = e.getData(IssueDataKeys.REPO) ?: return
        PullRequestEditorOpener.open(project, repo, pullRequest.number)
    }
}

class OpenPullRequestInBrowserAction : SelectedPullRequestAction() {
    init {
        templatePresentation.icon = AllIcons.General.Web
    }

    override fun perform(e: AnActionEvent, pullRequest: PullRequest) = BrowserUtil.browse(pullRequest.url)
}

class CopyPullRequestLinkAction : SelectedPullRequestAction() {
    init {
        templatePresentation.icon = AllIcons.Actions.Copy
    }

    override fun perform(e: AnActionEvent, pullRequest: PullRequest) =
        CopyPasteManager.getInstance().setContents(StringSelection(pullRequest.url))
}
