package io.github.natank25.pullrequests.review

import io.github.natank25.pullrequests.checkout.WorktreeRemoval
import com.intellij.ui.components.JBCheckBox
import com.intellij.ide.util.PropertiesComponent
import com.intellij.collaboration.ui.codereview.comment.CodeReviewCommentTextFieldFactory
import com.intellij.collaboration.ui.codereview.comment.CommentInputActionsComponentFactory
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.PullRequest
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Point
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Submits the viewer's review: the pending review with its comments when there is one, else a review with only a
 * summary. [onDone] closes the popup.
 */
internal class SubmitReviewViewModel(
    private val cs: CoroutineScope,
    private val project: Project,
    private val info: ReviewDiffInfo,
    private val pullRequest: PullRequest,
    val viewerIsAuthor: Boolean,
    val pendingReview: PendingReview?,
    private val onDone: () -> Unit,
) {
    private val threads get() = project.service<ReviewThreads>()
    private val busy = MutableStateFlow(false)
    private val failure = MutableStateFlow<GitHubApiError?>(null)

    /** The summary, in the same comment field the diff uses. */
    val summary = NewCommentViewModel(project, cs, "")
    val isBusy: StateFlow<Boolean> = busy.asStateFlow()
    val error: StateFlow<GitHubApiError?> = failure.asStateFlow()

    /** Request Changes and Comment need something to say: a summary or pending comments. */
    val hasContent = combine(summary.text, MutableStateFlow(pendingReview?.commentCount ?: 0)) { text, count -> text.isNotBlank() || count > 0 }

    fun submit(event: ReviewEvent) = run { threads.submitReview(info, pullRequest, event, summary.text.value) }

    fun discard() {
        val review = pendingReview ?: return
        run { threads.discardReview(info.repo, info.number, review.id) }
    }

    private fun run(action: suspend () -> GitHubApiError?) {
        if (busy.value) return
        busy.value = true
        cs.launch {
            val result = action()
            busy.value = false
            failure.value = result
            if (result == null) withContext(Dispatchers.EDT) { onDone() }
        }
    }
}

/**
 * The review popup, laid out like the bundled GitHub plugin's (whose popup class is internal API): the summary,
 * Approve / Request Changes / Comment, and discarding the pending review.
 */
internal object SubmitReviewPopup {
    fun show(project: Project, info: ReviewDiffInfo, pullRequest: PullRequest, viewerIsAuthor: Boolean, pendingReview: PendingReview?, anchor: JComponent) {
        val cs = project.service<PluginScope>().childScope()
        lateinit var popup: JBPopup
        // In a review worktree's window, it can go once the review is in.
        val worktree = service<WorktreeRemoval>().reviewWorktree(project, info.repo, info.number)
        val deleteWorktree = worktree?.let {
            JBCheckBox(MyMessageBundle.message("pr.worktree.delete.after"), PropertiesComponent.getInstance().getBoolean(DELETE_WORKTREE_KEY)).apply {
                toolTipText = MyMessageBundle.message("pr.worktree.delete.after.tooltip")
                addActionListener { PropertiesComponent.getInstance().setValue(DELETE_WORKTREE_KEY, isSelected) }
            }
        }
        val vm = SubmitReviewViewModel(cs, project, info, pullRequest, viewerIsAuthor, pendingReview) {
            popup.cancel()
            if (worktree != null && deleteWorktree?.isSelected == true) service<WorktreeRemoval>().closeAndRemove(project, worktree, info.number)
        }
        val content = content(cs, project, vm, deleteWorktree)
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(content, null)
            .setTitle(MyMessageBundle.message("pr.review.submit.title"))
            .setMovable(true)
            .setResizable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(false)
            .createPopup()
        Disposer.register(popup) { cs.cancel() }
        popup.show(RelativePoint(anchor, Point(0, anchor.height)))
        vm.summary.requestFocus()
    }

    private const val DELETE_WORKTREE_KEY = "GHInPlace.review.deleteWorktreeAfterSubmit"

    private fun content(cs: CoroutineScope, project: Project, vm: SubmitReviewViewModel, deleteWorktree: JComponent?): JComponent {
        val field = CodeReviewCommentTextFieldFactory.createIn(
            cs, vm.summary,
            CommentInputActionsComponentFactory.Config(
                primaryAction = MutableStateFlow(null),
                submitHint = MutableStateFlow(""),
            ),
            null,
        ).apply { preferredSize = JBUI.size(480, 120) }

        val buttons = JPanel(HorizontalLayout(JBUI.scale(8))).apply { isOpaque = false }
        fun button(key: String, event: ReviewEvent, needsContent: Boolean) = JButton(MyMessageBundle.message(key)).apply {
            addActionListener { vm.submit(event) }
            cs.launch(Dispatchers.EDT) {
                combine(vm.isBusy, vm.hasContent) { busy, content -> !busy && (content || !needsContent) }.collect { isEnabled = it }
            }
        }
        // GitHub does not let authors approve or request changes on their own pull request.
        if (!vm.viewerIsAuthor) {
            buttons.add(button("pr.review.submit.approve", ReviewEvent.APPROVE, needsContent = false))
            buttons.add(button("pr.review.submit.request.changes", ReviewEvent.REQUEST_CHANGES, needsContent = true))
        }
        buttons.add(button("pr.review.submit.comment", ReviewEvent.COMMENT, needsContent = true))

        val pending = vm.pendingReview
        val header = BorderLayoutPanel().apply {
            isOpaque = false
            val count = pending?.commentCount ?: 0
            addToCenter(JBLabel(MyMessageBundle.message("pr.review.submit.pending.count", count)).apply {
                foreground = NamedColorUtil.getInactiveTextColor()
            })
            if (pending != null) addToRight(ActionLink(MyMessageBundle.message("pr.review.discard")) {
                val confirmed = MessageDialogBuilder.yesNo(
                    MyMessageBundle.message("pr.review.discard.title"),
                    MyMessageBundle.message("pr.review.discard.question", count),
                ).ask(project)
                if (confirmed) vm.discard()
            })
        }
        val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground(); isVisible = false }
        cs.launch(Dispatchers.EDT) {
            vm.error.collect {
                error.text = it?.toUserMessage().orEmpty()
                error.isVisible = it != null
            }
        }
        return JPanel(VerticalLayout(JBUI.scale(8))).apply {
            border = JBUI.Borders.empty(10)
            add(header)
            add(field)
            add(error)
            deleteWorktree?.let(::add)
            add(buttons)
        }
    }
}
