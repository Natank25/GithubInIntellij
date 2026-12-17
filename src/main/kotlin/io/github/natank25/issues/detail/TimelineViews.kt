package io.github.natank25.issues.detail

import com.intellij.openapi.components.service
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.ReviewState
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.MarkdownPane
import java.awt.FlowLayout
import java.time.Instant
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * Builds the Swing pieces of the issue view. [pane] creates a markdown pane wired to the view's link handling;
 * [editor] creates a Markdown editor holding the given text, for editing a comment in place.
 */
internal class TimelineViews(private val pane: () -> MarkdownPane, private val editor: (String) -> MarkdownEditor) {

    /** What a comment card offers; null callbacks hide the matching link. */
    class CommentActions(
        val onSave: ((String, (String?) -> Unit) -> Unit)?,
        val onDelete: (() -> Unit)?,
        val url: String?,
    )

    /** [onTask]: the body's task checkboxes can be ticked, and this gets the clicked one's index. */
    fun commentCard(
        author: Actor?, createdAt: Instant, editedAt: Instant?, body: String, verb: String, actions: CommentActions,
        onTask: ((Int) -> Unit)? = null,
    ): JComponent {
        val card = BorderLayoutPanel().apply {
            border = JBUI.Borders.compound(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(8, 10))
            isOpaque = false
        }
        val bodyPane = pane().apply {
            onTaskToggle = onTask
            setMarkdown(body.ifBlank { "*${MyMessageBundle.message("issue.detail.no.description")}*" })
        }
        val links = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(8), 0)).apply { isOpaque = false }
        var openEditor: MarkdownEditor? = null

        fun showBody() {
            openEditor?.let(Disposer::dispose)
            openEditor = null
            card.removeAll()
            card.addToTop(header(author, createdAt, editedAt, verb, links))
            card.addToCenter(bodyPane)
            card.revalidate()
            card.repaint()
        }

        fun showEditor() {
            val area = editor(body).also { openEditor = it }
            val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground(); isVisible = false }
            val save = JButton(MyMessageBundle.message("issue.detail.comment.save"))
            val cancel = JButton(MyMessageBundle.message("issue.detail.comment.cancel")).apply { addActionListener { showBody() } }
            save.addActionListener {
                save.isEnabled = false
                actions.onSave?.invoke(area.text) { failure ->
                    save.isEnabled = true
                    error.text = failure.orEmpty()
                    error.isVisible = failure != null
                }
            }
            card.removeAll()
            card.addToTop(header(author, createdAt, editedAt, verb, null))
            card.addToCenter(area.component.apply { preferredSize = JBUI.size(400, 180) })
            card.addToBottom(BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(6)
                addToCenter(error)
                addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                    isOpaque = false
                    add(cancel)
                    add(save)
                })
            })
            card.revalidate()
            card.repaint()
            area.preferredFocusedComponent?.requestFocusInWindow()
        }

        actions.onSave?.let { links.add(ActionLink(MyMessageBundle.message("issue.detail.comment.edit")) { showEditor() }) }
        actions.onDelete?.let { delete -> links.add(ActionLink(MyMessageBundle.message("issue.detail.comment.delete")) { delete() }) }
        showBody()
        return card
    }

    private fun header(author: Actor?, createdAt: Instant, editedAt: Instant?, verb: String, links: JComponent?): JComponent {
        val login = author?.login ?: MyMessageBundle.message("issue.author.ghost")
        val avatar = JBLabel()
        author?.let { avatar.icon = service<AvatarCache>().icon(it.avatarUrl, 20) { avatar.repaint() } }
        val text = JBLabel().apply {
            val edited = if (editedAt != null) " · ${MyMessageBundle.message("issue.detail.edited")}" else ""
            text = "<html><b>${esc(login)}</b> ${esc(verb)} ${esc(DateFormats.texts.prettyDateTime(createdAt))}${esc(edited)}</html>"
            iconTextGap = JBUI.scale(6)
            icon = avatar.icon
        }
        return BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyBottom(6)
            addToCenter(text)
            links?.let { addToRight(it) }
        }
    }

    /** One line for a timeline event, e.g. "octocat added the bug label · 3 days ago". */
    fun eventRow(item: TimelineItem, issueLinkFor: (TimelineItem.Reference) -> String): JComponent? {
        val who = "<b>${esc(item.actor?.login ?: MyMessageBundle.message("issue.author.ghost"))}</b>"
        val html = when (item) {
            is TimelineItem.Comment -> return null
            is TimelineItem.Labeled -> MyMessageBundle.message(
                if (item.added) "issue.event.labeled" else "issue.event.unlabeled", who, "<code>${esc(item.label.name)}</code>")
            is TimelineItem.Assigned -> when {
                item.assignee != null && item.assignee.login == item.actor?.login ->
                    MyMessageBundle.message(if (item.added) "issue.event.self.assigned" else "issue.event.self.unassigned", who)
                else -> MyMessageBundle.message(
                    if (item.added) "issue.event.assigned" else "issue.event.unassigned", who,
                    "<b>${esc(item.assignee?.login ?: MyMessageBundle.message("issue.author.ghost"))}</b>")
            }
            is TimelineItem.Closed -> MyMessageBundle.message(
                when (item.stateReason) {
                    IssueStateReason.NOT_PLANNED -> "issue.event.closed.not.planned"
                    IssueStateReason.DUPLICATE -> "issue.event.closed.duplicate"
                    IssueStateReason.COMPLETED -> "issue.event.closed.completed"
                    else -> "issue.event.closed"
                }, who)
            is TimelineItem.Reopened -> MyMessageBundle.message("issue.event.reopened", who)
            is TimelineItem.Renamed -> MyMessageBundle.message("issue.event.renamed", who, "<s>${esc(item.from)}</s>", "<b>${esc(item.to)}</b>")
            is TimelineItem.Milestoned -> MyMessageBundle.message(
                if (item.added) "issue.event.milestoned" else "issue.event.demilestoned", who, "<b>${esc(item.milestoneTitle)}</b>")
            is TimelineItem.CrossReferenced -> {
                val source = item.source
                val link = "<a href=\"${esc(issueLinkFor(source))}\">${esc(source.repository)}#${source.number}</a> ${esc(source.title)}"
                MyMessageBundle.message(if (item.willClose) "issue.event.will.close" else "issue.event.mentioned", who, link)
            }
            is TimelineItem.Review -> {
                val text = MyMessageBundle.message(reviewKey(item.state), who)
                if (item.codeCommentCount == 0) text
                else "$text · <a href=\"${esc(item.url)}\">${esc(MyMessageBundle.message("pr.event.review.code.comments", item.codeCommentCount))}</a>"
            }
            is TimelineItem.Commit -> {
                val author = item.actor?.login ?: item.authorName ?: MyMessageBundle.message("issue.author.ghost")
                MyMessageBundle.message("pr.event.commit", "<b>${esc(author)}</b>", "<code>${esc(item.abbreviatedOid)}</code>", esc(item.headline))
            }
            is TimelineItem.ForcePushed -> MyMessageBundle.message("pr.event.force.pushed", who,
                "<code>${esc(item.before ?: "?")}</code>", "<code>${esc(item.after ?: "?")}</code>")
            is TimelineItem.Merged -> MyMessageBundle.message("pr.event.merged", who,
                "<code>${esc(item.commit ?: "?")}</code>", "<code>${esc(item.into)}</code>")
            is TimelineItem.ReviewRequested -> MyMessageBundle.message(
                if (item.added) "pr.event.review.requested" else "pr.event.review.request.removed", who,
                "<b>${esc(item.reviewer ?: MyMessageBundle.message("issue.author.ghost"))}</b>")
            is TimelineItem.DraftChanged -> MyMessageBundle.message(if (item.ready) "pr.event.ready" else "pr.event.draft", who)
            is TimelineItem.HeadRefDeleted -> MyMessageBundle.message("pr.event.branch.deleted", who, "<code>${esc(item.branch)}</code>")
            is TimelineItem.BaseRefChanged -> MyMessageBundle.message("pr.event.base.changed", who,
                "<code>${esc(item.from)}</code>", "<code>${esc(item.to)}</code>")
        }
        val time = esc(DateFormats.texts.prettyDateTime(item.createdAt))
        return pane().apply {
            font = JBFont.small()
            setTrustedHtml("<span>$html · <font color=\"${hex()}\">$time</font></span>")
            border = JBUI.Borders.emptyLeft(12)
        }
    }

    private fun reviewKey(state: ReviewState) = when (state) {
        ReviewState.APPROVED -> "pr.event.review.approved"
        ReviewState.CHANGES_REQUESTED -> "pr.event.review.changes.requested"
        ReviewState.DISMISSED -> "pr.event.review.dismissed"
        ReviewState.COMMENTED, ReviewState.PENDING -> "pr.event.review.commented"
    }

    /** The verb of a review card's header, e.g. "approved these changes". */
    fun reviewVerb(state: ReviewState): String = MyMessageBundle.message(reviewKey(state), "").trim()

    private fun hex(): String = NamedColorUtil.getInactiveTextColor().let { "#%02x%02x%02x".format(it.red, it.green, it.blue) }

    companion object {
        fun esc(text: String): String = StringUtil.escapeXmlEntities(text)
    }
}
