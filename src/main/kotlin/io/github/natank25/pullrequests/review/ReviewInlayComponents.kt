package io.github.natank25.pullrequests.review

import io.github.natank25.api.model.DiffSide
import com.intellij.collaboration.ui.CollaborationToolsUIUtil
import com.intellij.collaboration.ui.EditableComponentFactory
import com.intellij.collaboration.ui.codereview.CodeReviewChatItemUIUtil
import com.intellij.collaboration.ui.codereview.comment.CodeReviewCommentTextFieldFactory
import com.intellij.collaboration.ui.codereview.comment.CodeReviewCommentUIUtil
import com.intellij.collaboration.ui.codereview.comment.CodeReviewSubmittableTextViewModelBase
import com.intellij.collaboration.ui.codereview.comment.CodeReviewTextEditingViewModel
import com.intellij.collaboration.ui.codereview.comment.CommentInputActionsComponentFactory
import com.intellij.collaboration.ui.codereview.comment.createEditActionsConfig
import com.intellij.collaboration.ui.codereview.comment.submitActionIn
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.components.panels.Wrapper
import com.intellij.util.ui.EmptyIcon
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.PendingReview
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.pullrequests.detail.NumberLinks
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.notifyFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The components shown under lines of a pull request's diff, built from `collaborationTools` like the bundled
 * GitHub plugin's: a review thread (comments, edit, delete, reply, resolve) and a new comment being written.
 * Comment text from GitHub still goes through [MarkdownPane], which sanitizes it.
 */
internal class ReviewInlayComponents(private val project: Project, private val info: ReviewDiffInfo) {
    private val threads get() = project.service<ReviewThreads>()
    private val type = CodeReviewChatItemUIUtil.ComponentType.COMPACT

    fun thread(cs: CoroutineScope, inlay: ReviewInlay.Thread): JComponent {
        val comments = JPanel(VerticalLayout(0)).apply { isOpaque = false }
        val footer = Wrapper().apply { isOpaque = false }
        val writingReply = MutableStateFlow(false)
        var commentsScope: CoroutineScope? = null

        cs.launch(Dispatchers.EDT) {
            inlay.thread.collect { thread ->
                commentsScope?.cancel()
                val scope = childScope(cs).also { commentsScope = it }
                comments.removeAll()
                thread.comments.forEach { comments.add(comment(scope, thread, it)) }
                comments.revalidate()
                comments.repaint()
            }
        }
        cs.launch(Dispatchers.EDT) {
            var footerScope: CoroutineScope? = null
            writingReply.collect { writing ->
                footerScope?.cancel()
                val scope = childScope(cs).also { footerScope = it }
                footer.setContent(if (writing) replyField(scope, inlay, writingReply) else threadActions(scope, inlay, writingReply))
                footer.revalidate()
                footer.repaint()
            }
        }
        val content = JPanel(VerticalLayout(0)).apply {
            isOpaque = false
            border = JBUI.Borders.empty(CodeReviewCommentUIUtil.getInlayPadding(type))
            add(comments)
            add(footer)
        }
        return inInlayPanel(content)
    }

    fun newComment(cs: CoroutineScope, inlay: ReviewInlay.NewComment, pendingReview: StateFlow<PendingReview?>): JComponent {
        val draft = inlay.draft
        val vm = NewCommentViewModel(project, cs, draft.text.value)
        cs.launch { vm.text.collect { draft.text.value = it } }

        fun submitAction(key: String, mode: NewCommentMode) = vm.submitActionIn(cs, MyMessageBundle.message(key)) {
            vm.send { body ->
                draft.text.value = body
                threads.send(info, draft, mode)
            }
        }
        val startReview = submitAction("pr.review.new.start", NewCommentMode.REVIEW)
        val addToReview = submitAction("pr.review.new.add", NewCommentMode.REVIEW)
        val single = submitAction("pr.review.new.single", NewCommentMode.SINGLE)
        // Into the pending review when there is one; otherwise starting a review comes first, as on GitHub.
        val primary = pendingReview.map { if (it == null) startReview else addToReview }.stateIn(cs, SharingStarted.Eagerly, startReview)
        val secondary = pendingReview.map { listOf(single) }.stateIn(cs, SharingStarted.Eagerly, listOf(single))
        val cancel = action(MyMessageBundle.message("pr.review.new.cancel")) {
            val discard = vm.text.value.isBlank() || MessageDialogBuilder.yesNo(
                MyMessageBundle.message("pr.review.new.discard.title"),
                MyMessageBundle.message("pr.review.new.discard.question"),
            ).ask(project)
            if (discard) threads.cancelDraft(info.repo, info.number, draft)
        }
        val config = CommentInputActionsComponentFactory.Config(
            primaryAction = primary,
            secondaryActions = secondary,
            cancelAction = MutableStateFlow(cancel),
            submitHint = MutableStateFlow(MyMessageBundle.message("pr.review.new.hint", CommentInputActionsComponentFactory.submitShortcutText)),
        )
        val field = CodeReviewCommentTextFieldFactory.createIn(cs, vm, config, null).apply {
            border = JBUI.Borders.empty(type.inputPaddingInsets)
        }
        vm.requestFocus()
        return inInlayPanel(field)
    }

    private fun comment(cs: CoroutineScope, thread: ReviewThread, comment: IssueComment): JComponent {
        val body = MarkdownPane(info.repo.server.webUrl.trimEnd('/') + "/", onIssueLink = { NumberLinks.open(project, cs, info.repo, it) })
            .apply { setMarkdown(SuggestedChanges.toMarkdown(comment.body, thread, MyMessageBundle.message("pr.review.suggested.change"))) }
        val editing = MutableStateFlow<EditCommentViewModel?>(null)
        val editable = EditableComponentFactory.create(cs, body, editing) { vm ->
            CodeReviewCommentTextFieldFactory.createIn(this, vm, createEditActionsConfig(vm), null)
        }

        val login = comment.author?.login ?: MyMessageBundle.message("issue.author.ghost")
        val title = JPanel(HorizontalLayout(JBUI.scale(6))).apply {
            isOpaque = false
            val edited = if (comment.lastEditedAt != null) " · ${MyMessageBundle.message("issue.detail.edited")}" else ""
            add(JBLabel("<html><b>${esc(login)}</b> ${esc(DateFormats.texts.prettyDateTime(comment.createdAt))}${esc(edited)}</html>"))
            if (comment.id in thread.pendingCommentIds) add(CollaborationToolsUIUtil.createTagLabel(MyMessageBundle.message("pr.review.tag.pending")))
            if (thread.isResolved && comment === thread.comments.first()) {
                add(CollaborationToolsUIUtil.createTagLabel(MyMessageBundle.message("pr.review.tag.resolved")))
            }
        }
        val actions = JPanel(HorizontalLayout(JBUI.scale(4))).apply {
            isOpaque = false
            // Like the bundled plugin: applied to the local file; the line must still exist on the head side.
            val suggestion = if (thread.side == DiffSide.RIGHT && thread.line != null && !thread.isOutdated) SuggestedChanges.suggestion(comment.body) else null
            if (suggestion != null) add(ActionLink(MyMessageBundle.message("pr.review.suggestion.apply")) {
                SuggestionApplier.apply(project, info, thread, suggestion)
            })
            if (comment.viewerCanUpdate) add(CodeReviewCommentUIUtil.createEditButton {
                editing.value = EditCommentViewModel(project, cs, comment.body,
                    onSave = { text -> threads.updateComment(info.repo, info.number, comment.id, text) },
                    onStop = { editing.value = null })
            })
            if (comment.viewerCanDelete) add(CodeReviewCommentUIUtil.createDeleteCommentIconButton {
                val confirmed = MessageDialogBuilder.yesNo(
                    MyMessageBundle.message("issue.detail.comment.delete.title"),
                    MyMessageBundle.message("issue.detail.comment.delete.question"),
                ).ask(project)
                if (confirmed) change(cs) { threads.deleteComment(info.repo, info.number, comment.id) }
            })
        }

        lateinit var item: JComponent
        item = CodeReviewChatItemUIUtil.build(type, { size -> avatar(comment, size) { item.repaint() } }, editable) {
            iconTooltip = login
            maxContentWidth = null
            withHeader(title, actions)
        }
        return item
    }

    private fun threadActions(cs: CoroutineScope, inlay: ReviewInlay.Thread, writingReply: MutableStateFlow<Boolean>): JComponent {
        val panel = JPanel(HorizontalLayout(JBUI.scale(12))).apply {
            isOpaque = false
            border = JBUI.Borders.empty(8, type.fullLeftShift)
        }
        cs.launch(Dispatchers.EDT) {
            inlay.thread.collect { thread ->
                panel.removeAll()
                if (thread.viewerCanReply) panel.add(ActionLink(MyMessageBundle.message("pr.thread.reply")) { writingReply.value = true })
                val canToggle = if (thread.isResolved) thread.viewerCanUnresolve else thread.viewerCanResolve
                if (canToggle) {
                    val key = if (thread.isResolved) "pr.thread.unresolve" else "pr.thread.resolve"
                    panel.add(ActionLink(MyMessageBundle.message(key)) {
                        change(cs) { threads.setResolved(info.repo, info.number, thread.id, !thread.isResolved) }
                    })
                }
                panel.revalidate()
                panel.repaint()
            }
        }
        return panel
    }

    private fun replyField(cs: CoroutineScope, inlay: ReviewInlay.Thread, writingReply: MutableStateFlow<Boolean>): JComponent {
        val vm = NewCommentViewModel(project, cs, "")
        val send = vm.submitActionIn(cs, MyMessageBundle.message("pr.thread.reply")) {
            vm.send { body ->
                threads.reply(info.repo, info.number, inlay.thread.value.id, body).also { failure ->
                    if (failure == null) writingReply.value = false
                }
            }
        }
        val config = CommentInputActionsComponentFactory.Config(
            primaryAction = MutableStateFlow(send),
            cancelAction = MutableStateFlow(action(MyMessageBundle.message("pr.review.new.cancel")) { writingReply.value = false }),
            submitHint = MutableStateFlow(MyMessageBundle.message("pr.review.reply.hint", CommentInputActionsComponentFactory.submitShortcutText)),
        )
        vm.requestFocus()
        return CodeReviewCommentTextFieldFactory.createIn(cs, vm, config, null).apply {
            border = JBUI.Borders.empty(type.inputPaddingInsets)
        }
    }

    /** The bordered bubble the bundled plugin puts under lines, indented like its own. */
    private fun inInlayPanel(content: JComponent): JComponent =
        Wrapper(CodeReviewCommentUIUtil.createEditorInlayPanel(content)).apply {
            border = JBUI.Borders.empty(8, 34, 8, 0)
        }

    private fun avatar(comment: IssueComment, size: Int, onLoaded: () -> Unit): Icon =
        comment.author?.let { service<AvatarCache>().icon(it.avatarUrl, size, onLoaded) } ?: EmptyIcon.create(size)

    /** Runs a thread change in the background; a failure becomes a notification. */
    private fun change(cs: CoroutineScope, action: suspend () -> GitHubApiError?) {
        cs.launch {
            action()?.let { notifyFailure(project, MyMessageBundle.message("pr.review.change.failed"), it) }
        }
    }

    private fun action(name: String, perform: () -> Unit): Action = object : AbstractAction(name) {
        override fun actionPerformed(e: ActionEvent?) = perform()
    }

    private fun esc(text: String) = StringUtil.escapeXmlEntities(text)

    private fun childScope(parent: CoroutineScope): CoroutineScope =
        CoroutineScope(parent.coroutineContext + SupervisorJob(parent.coroutineContext.job))
}

/** Text being written: a new comment or a reply. [send] fails the field with GitHub's error, or clears it. */
internal class NewCommentViewModel(project: Project, cs: CoroutineScope, initialText: String) :
    CodeReviewSubmittableTextViewModelBase(project, cs, initialText) {
    fun send(action: suspend (String) -> GitHubApiError?) = submit { body ->
        action(body.trim())?.let { throw GitHubApiException(it) }
        text.value = ""
    }
}

/** A comment being edited in place. */
internal class EditCommentViewModel(
    project: Project,
    cs: CoroutineScope,
    initialText: String,
    private val onSave: suspend (String) -> GitHubApiError?,
    private val onStop: () -> Unit,
) : CodeReviewSubmittableTextViewModelBase(project, cs, initialText), CodeReviewTextEditingViewModel {
    override fun save() = submit { body ->
        onSave(body.trim())?.let { throw GitHubApiException(it) }
        onStop()
    }

    override fun stopEditing() = onStop()
}
