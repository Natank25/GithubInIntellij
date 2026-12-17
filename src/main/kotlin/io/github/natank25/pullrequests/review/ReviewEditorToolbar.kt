package io.github.natank25.pullrequests.review

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.markup.InspectionWidgetActionProvider
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import io.github.natank25.MyMessageBundle
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener

/**
 * The "Review" drop-down at the top right of an editor in review mode (next to the inspection counts), like the
 * bundled GitHub plugin's, whose group is internal API: the pull request, reload its comments, unresolved or all
 * conversations, and turning review mode off. Only on the pull request's changed files while review mode is on.
 */
class ReviewEditorToolbarProvider : InspectionWidgetActionProvider {
    override fun createAction(editor: Editor): AnAction? = editor.project?.let { ReviewEditorToolbarGroup(editor) }
}

private class ReviewEditorToolbarGroup(private val editor: Editor) : ActionGroup(), DumbAware {
    init {
        templatePresentation.isPopupGroup = true
        templatePresentation.putClientProperty(ActionUtil.HIDE_DROPDOWN_ICON, true)
        templatePresentation.putClientProperty(ActionUtil.USE_SMALL_FONT_IN_TOOLBAR, true)
        templatePresentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
    }

    private fun mode() = editor.project?.service<ReviewMode>()

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val session = mode()?.sessionFor(editor)
        e.presentation.isEnabledAndVisible = session != null
        if (session == null) return
        e.presentation.text = MyMessageBundle.message("pr.review.editor.title")
        e.presentation.description = MyMessageBundle.message("pr.review.editor.description", session.info.number)
    }

    override fun getChildren(e: AnActionEvent?): Array<AnAction> = arrayOf(
        OpenPullRequest(), Reload(), Separator.create(),
        ShowOption(showResolved = false), ShowOption(showResolved = true), Separator.create(),
        TurnOff(),
    )

    private inner class OpenPullRequest : DumbAwareAction(MyMessageBundle.message("pr.review.editor.open"), null, AllIcons.Vcs.Vendors.Github) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            val session = mode()?.sessionFor(editor)
            e.presentation.isEnabledAndVisible = session != null
            if (session != null) e.presentation.text = MyMessageBundle.message("pr.review.editor.open", session.info.number)
        }
        override fun actionPerformed(e: AnActionEvent) {
            val session = mode()?.sessionFor(editor) ?: return
            PullRequestEditorOpener.open(editor.project ?: return, session.info.repo, session.info.number)
        }
    }

    private inner class Reload : DumbAwareAction(MyMessageBundle.message("pr.review.editor.reload"), null, AllIcons.Actions.Refresh) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun actionPerformed(e: AnActionEvent) {
            val session = mode()?.sessionFor(editor) ?: return
            editor.project?.service<ReviewThreads>()?.refresh(session.info.repo, session.info.number)
        }
    }

    private inner class ShowOption(private val showResolved: Boolean) : DumbAwareToggleAction(
        MyMessageBundle.message(if (showResolved) "pr.review.editor.show.all" else "pr.review.editor.show.unresolved"),
    ) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun isSelected(e: AnActionEvent) = mode()?.showResolved?.value == showResolved
        override fun setSelected(e: AnActionEvent, state: Boolean) {
            mode()?.setShowResolved(showResolved)
        }
    }

    private inner class TurnOff : DumbAwareAction(MyMessageBundle.message("pr.review.editor.off")) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun actionPerformed(e: AnActionEvent) {
            mode()?.setEnabled(false)
        }
    }
}
