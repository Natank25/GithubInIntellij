package io.github.natank25.pullrequests.list

import com.intellij.openapi.components.service
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.ChecksState
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewDecision
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.plainForSwing
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

/**
 * One pull request row:
 * ```
 * (o) Title of the pull request               [bug]   (•) (@)(@)  [] 5
 *     #17 opened Nov 2 by octocat · feature → main · Approved
 * ```
 * The dot is the head commit's checks (green, red or yellow).
 */
class PullRequestCellRenderer(private val list: JList<*>) : ListCellRenderer<PullRequest> {
    private val stateIcon = JBLabel()
    private val title = JBLabel()
    private val chips = LabelChips()
    private val details = JBLabel().apply { font = JBUI.Fonts.smallFont() }
    private val checks = JBLabel()
    private val assignees = JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(2), 0)).apply { isOpaque = false }
    private val comments = JBLabel().apply { iconTextGap = JBUI.scale(2) }

    private val component = BorderLayoutPanel().apply {
        border = JBUI.Borders.empty(5, 8)
        addToLeft(BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyRight(6)
            addToTop(stateIcon)
        })
        addToCenter(BorderLayoutPanel().apply {
            isOpaque = false
            addToTop(BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(title)
                addToRight(BorderLayoutPanel().apply {
                    isOpaque = false
                    border = JBUI.Borders.emptyLeft(6)
                    addToCenter(chips)
                })
            })
            addToBottom(details)
        })
        addToRight(BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyLeft(8)
            addToLeft(checks)
            addToCenter(assignees)
            addToRight(comments)
        })
    }

    override fun getListCellRendererComponent(
        list: JList<out PullRequest>, value: PullRequest, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
    ): Component {
        val focused = list.hasFocus()
        component.background = UIUtil.getListBackground(isSelected, focused)
        val foreground = UIUtil.getListForeground(isSelected, focused)
        val secondary = if (isSelected && focused) foreground else NamedColorUtil.getInactiveTextColor()

        stateIcon.icon = GHInPlaceIcons.forPullRequest(value.state, value.isDraft)
        title.text = plainForSwing(value.title)
        title.foreground = foreground
        chips.labels = value.labels
        details.text = plainForSwing(detailsText(value))
        details.foreground = secondary

        checks.icon = GHInPlaceIcons.forChecks(value.checks)
        checks.isVisible = value.checks != null
        checks.border = JBUI.Borders.emptyRight(4)
        // JList asks the row component itself for tooltips, not the label under the mouse.
        component.toolTipText = value.checks?.let(::checksText)

        assignees.removeAll()
        val avatars = service<AvatarCache>()
        value.assignees.take(MAX_AVATARS).forEach { actor ->
            assignees.add(JBLabel(avatars.icon(actor.avatarUrl, AVATAR_SIZE) { this.list.repaint() }))
        }
        comments.isVisible = value.commentCount > 0
        comments.icon = GHInPlaceIcons.Comment
        comments.text = value.commentCount.toString()
        comments.foreground = secondary
        return component
    }

    companion object {
        private const val AVATAR_SIZE = 18
        private const val MAX_AVATARS = 3

        /** "#17 opened Nov 2 by octocat · feature → main · Approved", or "was merged" / "was closed". */
        fun detailsText(pr: PullRequest): String {
            val author = pr.author?.login ?: MyMessageBundle.message("issue.author.ghost")
            val dates = DateFormats.texts
            val opened = when (pr.state) {
                PullRequestState.OPEN ->
                    MyMessageBundle.message("pr.list.details.opened", pr.number, dates.prettyDate(pr.createdAt), author)
                PullRequestState.MERGED ->
                    MyMessageBundle.message("pr.list.details.merged", pr.number, author, dates.prettyDate(pr.mergedAt ?: pr.updatedAt))
                PullRequestState.CLOSED ->
                    MyMessageBundle.message("pr.list.details.closed", pr.number, author, dates.prettyDate(pr.closedAt ?: pr.updatedAt))
            }
            val parts = mutableListOf(opened, MyMessageBundle.message("pr.list.details.branches", pr.headLabel, pr.baseRefName))
            if (pr.state == PullRequestState.OPEN) {
                if (pr.isDraft) parts += MyMessageBundle.message("pr.draft")
                else reviewText(pr.reviewDecision)?.let(parts::add)
            }
            return parts.joinToString(" · ")
        }

        fun reviewText(decision: ReviewDecision?): String? = when (decision) {
            ReviewDecision.APPROVED -> MyMessageBundle.message("pr.review.approved")
            ReviewDecision.CHANGES_REQUESTED -> MyMessageBundle.message("pr.review.changes.requested")
            ReviewDecision.REVIEW_REQUIRED -> MyMessageBundle.message("pr.review.required")
            null -> null
        }

        fun checksText(state: ChecksState): String = when (state) {
            ChecksState.SUCCESS -> MyMessageBundle.message("pr.checks.success")
            ChecksState.FAILURE -> MyMessageBundle.message("pr.checks.failure")
            ChecksState.PENDING -> MyMessageBundle.message("pr.checks.pending")
        }
    }
}
