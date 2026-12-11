package io.github.natank25.issues.list

import com.intellij.openapi.components.service
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueState
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.plainForSwing
import java.awt.Component
import java.awt.FlowLayout
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

/**
 * One issue row:
 * ```
 * (o) Title of the issue                      [bug] [ui]     (@)(@)  [] 5
 *     #17 opened Nov 2 by octocat · v1.0
 * ```
 */
class IssueCellRenderer(private val list: JList<*>) : ListCellRenderer<Issue> {
    private val stateIcon = JBLabel()
    private val title = JBLabel()
    private val chips = LabelChips()
    private val details = JBLabel().apply { font = JBUI.Fonts.smallFont() }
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
            addToCenter(assignees)
            addToRight(comments)
        })
    }

    override fun getListCellRendererComponent(
        list: JList<out Issue>, value: Issue, index: Int, isSelected: Boolean, cellHasFocus: Boolean,
    ): Component {
        val focused = list.hasFocus()
        component.background = UIUtil.getListBackground(isSelected, focused)
        val foreground = UIUtil.getListForeground(isSelected, focused)
        val secondary = if (isSelected && focused) foreground else NamedColorUtil.getInactiveTextColor()

        stateIcon.icon = GHInPlaceIcons.forIssue(value)
        title.text = plainForSwing(value.title)
        title.foreground = foreground
        chips.labels = value.labels
        details.text = plainForSwing(detailsText(value))
        details.foreground = secondary

        assignees.removeAll()
        val avatars = service<AvatarCache>()
        value.assignees.take(MAX_AVATARS).forEach { actor ->
            assignees.add(JBLabel(avatars.icon(actor.avatarUrl, AVATAR_SIZE) { this.list.repaint() }).apply { toolTipText = actor.login })
        }
        comments.isVisible = value.commentCount > 0
        comments.icon = GHInPlaceIcons.Comment
        comments.text = value.commentCount.toString()
        comments.foreground = secondary
        return component
    }

    private fun detailsText(issue: Issue): String {
        val author = issue.author?.login ?: MyMessageBundle.message("issue.author.ghost")
        val base = if (issue.state == IssueState.OPEN) {
            MyMessageBundle.message("issue.list.details.opened", issue.number, DateFormats.texts.prettyDate(issue.createdAt), author)
        } else {
            val closedAt = issue.closedAt ?: issue.updatedAt
            MyMessageBundle.message("issue.list.details.closed", issue.number, author, DateFormats.texts.prettyDate(closedAt))
        }
        return issue.milestone?.let { "$base · ${it.title}" } ?: base
    }

    private companion object {
        const val AVATAR_SIZE = 18
        const val MAX_AVATARS = 3
    }
}
