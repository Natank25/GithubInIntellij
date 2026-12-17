package io.github.natank25.projects.board

import com.intellij.icons.AllIcons
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.OptionColor
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.plainForSwing
import com.intellij.util.ui.ColorIcon
import io.github.natank25.ui.LabelChips
import java.awt.Color
import java.awt.Component
import javax.swing.Icon
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListCellRenderer

/** GitHub's project option colors, for light and dark themes. */
fun OptionColor.toColor(): Color = when (this) {
    OptionColor.GRAY -> JBColor(0x6E7781, 0x8B949E)
    OptionColor.BLUE -> JBColor(0x0969DA, 0x388BFD)
    OptionColor.GREEN -> JBColor(0x1A7F37, 0x3FB950)
    OptionColor.YELLOW -> JBColor(0x9A6700, 0xD29922)
    OptionColor.ORANGE -> JBColor(0xBC4C00, 0xDB6D28)
    OptionColor.RED -> JBColor(0xCF222E, 0xF85149)
    OptionColor.PINK -> JBColor(0xBF3989, 0xDB61A2)
    OptionColor.PURPLE -> JBColor(0x8250DF, 0xA371F7)
}

fun ProjectItem.icon(): Icon = when (val content = content) {
    is ItemContent.IssueItem -> GHInPlaceIcons.forIssue(content.issue)
    is ItemContent.PullRequestItem -> GHInPlaceIcons.forPullRequest(content.state, content.isDraft)
    is ItemContent.DraftItem -> AllIcons.General.Note
}

/**
 * A card: "owner/repo #12" (repository only when it isn't [homeRepository]), the wrapped title, then labels and
 * assignees. Plain components, no HTML, so GitHub text needs no escaping.
 */
class BoardCardRenderer(
    private val homeRepository: () -> String?,
    private val cardWidth: () -> Int,
    private val fields: () -> List<ProjectField> = { emptyList() },
) : ListCellRenderer<ProjectItem> {
    private val heading = JBLabel().apply { font = JBUI.Fonts.smallFont() }
    private val title = JBTextArea().apply {
        lineWrap = true
        wrapStyleWord = true
        isEditable = false
        isOpaque = false
        border = null
        font = JBUI.Fonts.label()
    }
    private val chips = LabelChips(maxChips = 4)
    private val people = JBLabel().apply { font = JBUI.Fonts.smallFont() }

    /** One line per field the view shows on cards ("Estimate: 3"); only filled ones are visible. */
    private val fieldLines = List(MAX_FIELDS) { JBLabel().apply { font = JBUI.Fonts.smallFont() } }
    private val body = JPanel(VerticalLayout(JBUI.scale(3))).apply {
        isOpaque = false
        add(heading)
        add(title)
        add(chips)
        add(people)
        fieldLines.forEach(::add)
    }
    private val card = BorderLayoutPanel().apply {
        addToCenter(body)
        border = JBUI.Borders.compound(JBUI.Borders.customLine(JBColor.border(), 1), JBUI.Borders.empty(6, 8))
    }
    private val outer = BorderLayoutPanel().apply {
        isOpaque = false
        addToCenter(card)
        border = JBUI.Borders.empty(3, 4)
    }

    override fun getListCellRendererComponent(list: JList<out ProjectItem>, value: ProjectItem, index: Int, selected: Boolean, focused: Boolean): Component {
        val content = value.content
        val secondary = if (selected) UIUtil.getListSelectionForeground(list.hasFocus()) else NamedColorUtil.getInactiveTextColor()
        heading.icon = value.icon()
        heading.text = headingText(content)
        heading.foreground = secondary
        title.text = content.title
        title.foreground = if (selected) UIUtil.getListSelectionForeground(list.hasFocus()) else UIUtil.getListForeground()
        val labels = (content as? ItemContent.IssueItem)?.issue?.labels.orEmpty()
        chips.labels = labels
        chips.isVisible = labels.isNotEmpty()
        val logins = when (content) {
            is ItemContent.IssueItem -> content.issue.assignees.map { it.login }
            is ItemContent.PullRequestItem -> listOfNotNull(content.author?.login)
            is ItemContent.DraftItem -> emptyList()
        }
        people.text = logins.joinToString(" ") { "@$it" }
        people.foreground = secondary
        people.isVisible = logins.isNotEmpty()
        val shown = fields().mapNotNull { field ->
            ProjectTable.text(value, field, DateFormats.texts).takeIf { it.isNotEmpty() }?.let { field to it }
        }
        fieldLines.forEachIndexed { i, line ->
            val (field, text) = shown.getOrNull(i) ?: run {
                line.isVisible = false
                return@forEachIndexed
            }
            line.text = plainForSwing("${field.name}: $text")
            line.icon = ((value.values[field.id] as? FieldValue.SingleSelect)?.optionId)
                ?.let { id -> (field as? ProjectField.SingleSelect)?.options?.firstOrNull { it.id == id } }
                ?.let { ColorIcon(JBUI.scale(8), it.color.toColor()) }
            line.foreground = secondary
            line.isVisible = true
        }
        card.background = if (selected) UIUtil.getListSelectionBackground(list.hasFocus()) else UIUtil.getListBackground()
        // Fix the text area's width so its preferred height counts the wrapped lines.
        val textWidth = (cardWidth() - JBUI.scale(2 * 4 + 2 * 8 + 2)).coerceAtLeast(JBUI.scale(80))
        title.setSize(textWidth, Short.MAX_VALUE.toInt())
        return outer
    }

    private companion object {
        const val MAX_FIELDS = 3
    }

    private fun headingText(content: ItemContent): String {
        val home = homeRepository()
        fun prefix(repository: String) = if (home != null && repository.equals(home, ignoreCase = true)) "" else "$repository "
        return when (content) {
            is ItemContent.IssueItem -> "${prefix(content.repository)}#${content.issue.number}"
            is ItemContent.PullRequestItem -> {
                val state = when {
                    content.state == PullRequestState.MERGED -> MyMessageBundle.message("board.pr.merged")
                    content.state == PullRequestState.CLOSED -> MyMessageBundle.message("board.pr.closed")
                    content.isDraft -> MyMessageBundle.message("board.pr.draft")
                    else -> MyMessageBundle.message("board.pr.open")
                }
                "${prefix(content.repository)}#${content.number} · $state"
            }
            is ItemContent.DraftItem -> MyMessageBundle.message("board.draft")
        }
    }
}
