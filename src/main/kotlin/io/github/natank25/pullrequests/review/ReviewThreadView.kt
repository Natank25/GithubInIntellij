package io.github.natank25.pullrequests.review

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.issues.detail.TimelineViews
import io.github.natank25.pullrequests.detail.NumberLinks
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Container
import java.awt.Dimension
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JPanel

/**
 * One review thread, shown under its line in a diff: the comments (editable like timeline comments), a reply box
 * and Resolve / Unresolve. A resolved thread starts collapsed. [width] gives the width to lay out at, which
 * follows the editor's.
 */
internal class ReviewThreadView(
    private val project: Project,
    private val scope: CoroutineScope,
    /** Owns the reply and edit editors: the diff viewer. */
    private val parent: Disposable,
    private val info: ReviewDiffInfo,
    val thread: ReviewThread,
    private val width: () -> Int,
) : JPanel(VerticalLayout(JBUI.scale(6))) {

    private val threads get() = project.getService(ReviewThreads::class.java)
    private val views = TimelineViews(::newPane) { text -> MarkdownEditor(project, parent, text) }
    private var expanded = !thread.isResolved
    private val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground(); isVisible = false }
    private var replyEditor: MarkdownEditor? = null
    private var laidOutWidth = -1

    init {
        isOpaque = true
        background = UIUtil.getPanelBackground()
        border = JBUI.Borders.compound(
            JBUI.Borders.empty(4, 0, 6, 0),
            JBUI.Borders.customLine(JBColor.border()),
            JBUI.Borders.empty(6, 8),
        )
        render()
    }

    /** As wide as the editor allows, and as tall as the comments need at that width. */
    override fun getPreferredSize(): Dimension {
        val w = width().coerceAtLeast(JBUI.scale(300))
        if (w != laidOutWidth) {
            laidOutWidth = w
            setSize(w, Short.MAX_VALUE.toInt())
            layoutTree(this)
        }
        return Dimension(w, super.getPreferredSize().height)
    }

    private fun layoutTree(c: Container) {
        c.doLayout()
        c.components.forEach { if (it is Container) layoutTree(it) }
    }

    private fun render() {
        closeReply()
        removeAll()
        add(header())
        if (expanded) {
            thread.comments.forEach { add(commentCard(it)) }
            add(error)
            add(footer())
        }
        relayout()
    }

    private fun relayout() {
        laidOutWidth = -1
        revalidate()
        repaint()
    }

    private fun header(): JPanel = BorderLayoutPanel().apply {
        isOpaque = false
        val state = when {
            thread.isResolved -> MyMessageBundle.message("pr.thread.resolved")
            else -> MyMessageBundle.message("pr.thread.comments", thread.comments.size)
        }
        addToCenter(JBLabel(state).apply { font = JBFont.small(); foreground = NamedColorUtil.getInactiveTextColor() })
        if (thread.isResolved) {
            addToRight(ActionLink(MyMessageBundle.message(if (expanded) "pr.thread.hide" else "pr.thread.show")) {
                expanded = !expanded
                render()
            })
        }
    }

    private fun commentCard(comment: IssueComment) = views.commentCard(
        comment.author, comment.createdAt, comment.lastEditedAt, comment.body, MyMessageBundle.message("issue.detail.verb.commented"),
        TimelineViews.CommentActions(
            onSave = if (comment.viewerCanUpdate) { body, done ->
                scope.launch {
                    val failure = threads.updateComment(info.repo, info.number, comment.id, body)
                    withContext(Dispatchers.EDT) { done(failure?.toUserMessage()) }
                }
            } else null,
            onDelete = if (comment.viewerCanDelete) {
                {
                    val confirmed = MessageDialogBuilder.yesNo(
                        MyMessageBundle.message("issue.detail.comment.delete.title"),
                        MyMessageBundle.message("issue.detail.comment.delete.question"),
                    ).ask(project)
                    if (confirmed) submit { threads.deleteComment(info.repo, info.number, comment.id) }
                }
            } else null,
            url = comment.url,
        ),
    )

    private fun footer(): JPanel = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(10), 0)).apply {
        isOpaque = false
        if (thread.viewerCanReply) add(ActionLink(MyMessageBundle.message("pr.thread.reply")) { openReply(this) })
        if (thread.isResolved && thread.viewerCanUnresolve) {
            add(ActionLink(MyMessageBundle.message("pr.thread.unresolve")) { submit { threads.setResolved(info.repo, info.number, thread.id, false) } })
        }
        if (!thread.isResolved && thread.viewerCanResolve) {
            add(ActionLink(MyMessageBundle.message("pr.thread.resolve")) { submit { threads.setResolved(info.repo, info.number, thread.id, true) } })
        }
    }

    private fun openReply(footer: JPanel) {
        if (replyEditor != null) return
        val editor = MarkdownEditor(project, parent).apply { placeholder = MyMessageBundle.message("pr.thread.reply.placeholder") }
        replyEditor = editor
        val send = JButton(MyMessageBundle.message("pr.thread.reply"))
        val cancel = JButton(MyMessageBundle.message("issue.detail.comment.cancel"))
        val box = BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(editor.component.apply { preferredSize = JBUI.size(400, 120) })
            addToBottom(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), JBUI.scale(4))).apply {
                isOpaque = false
                add(cancel)
                add(send)
            })
        }
        cancel.addActionListener {
            remove(box)
            add(footer)
            closeReply()
            relayout()
        }
        send.addActionListener {
            if (editor.text.isBlank()) return@addActionListener
            send.isEnabled = false
            // Success reloads the threads, which rebuilds this view without the box.
            submit({ send.isEnabled = true }) { threads.reply(info.repo, info.number, thread.id, editor.text) }
        }
        remove(footer)
        add(box)
        relayout()
        editor.preferredFocusedComponent?.requestFocusInWindow()
    }

    private fun closeReply() {
        replyEditor?.let(Disposer::dispose)
        replyEditor = null
    }

    /** Runs a change in the background; shows its failure in the thread. */
    private fun submit(onFailure: () -> Unit = {}, action: suspend () -> GitHubApiError?) {
        error.isVisible = false
        scope.launch {
            val failure = action()
            withContext(Dispatchers.EDT) {
                if (failure != null) {
                    onFailure()
                    error.text = failure.toUserMessage()
                    error.isVisible = true
                    relayout()
                }
            }
        }
    }

    private fun newPane() = MarkdownPane(info.repo.server.webUrl.trimEnd('/') + "/", onIssueLink = { NumberLinks.open(project, scope, info.repo, it) })
}
