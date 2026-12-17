package io.github.natank25.projects.board

import com.intellij.ui.JBColor
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.projects.board.BoardState.Companion.numberOf
import io.github.natank25.projects.board.BoardState.Companion.repositoryOf
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.plainForSwing
import java.awt.Dimension
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * Next to the board: the selected card's title and its value in each of the project's own fields; click a value to
 * change it with the same editors as the table.
 */
internal class ItemDetailsPanel(
    private val onOpen: (ProjectItem) -> Unit,
    private val onClose: () -> Unit,
    private val onChange: (ProjectItem, ProjectField, FieldValue?) -> Unit,
) {
    private val content = JPanel(VerticalLayout(JBUI.scale(4))).apply { border = JBUI.Borders.empty(8, 10) }
    /** A line on the left separates it from the board; on a plain panel, since a scroll pane's look sets its own border. */
    val component: JComponent = BorderLayoutPanel().apply {
        border = JBUI.Borders.compound(JBUI.Borders.emptyLeft(6), JBUI.Borders.customLineLeft(JBColor.border()))
        addToCenter(JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            .apply { border = JBUI.Borders.empty() })
        preferredSize = Dimension(JBUI.scale(WIDTH), 0)
    }
    private var shown: Pair<ProjectItem, List<ProjectField>>? = null

    fun show(item: ProjectItem, fields: List<ProjectField>) {
        if (shown == item to fields) return
        shown = item to fields
        content.removeAll()
        content.add(BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(JBLabel(plainForSwing(heading(item)), item.icon(), JBLabel.LEADING).apply { foreground = NamedColorUtil.getInactiveTextColor() })
            addToRight(ActionLink(MyMessageBundle.message("board.details.close")) { onClose() })
        })
        content.add(JBLabel(plainForSwing(item.content.title)).apply { font = JBUI.Fonts.label().asBold() })
        content.add(ActionLink(MyMessageBundle.message("board.action.open")) { onOpen(item) })
        for (field in fields) {
            content.add(JBLabel(plainForSwing(field.name)).apply {
                foreground = NamedColorUtil.getInactiveTextColor()
                font = JBUI.Fonts.smallFont()
                border = JBUI.Borders.emptyTop(6)
            })
            val text = ProjectTable.text(item, field, DateFormats.texts).ifEmpty { MyMessageBundle.message("board.details.empty") }
            content.add(ActionLink(plainForSwing(text)) { event ->
                FieldEditorPopups.edit(item, field, event.source as JComponent, null) { onChange(item, field, it) }
            }.apply {
                icon = ((item.values[field.id] as? FieldValue.SingleSelect)?.optionId)
                    ?.let { id -> (field as? ProjectField.SingleSelect)?.options?.firstOrNull { it.id == id } }
                    ?.let { ColorIcon(JBUI.scale(10), it.color.toColor()) }
                toolTipText = MyMessageBundle.message("board.details.edit.tooltip")
            })
        }
        content.revalidate()
        content.repaint()
    }

    private fun heading(item: ProjectItem): String = listOfNotNull(repositoryOf(item), numberOf(item)?.let { "#$it" })
        .joinToString(" ").ifEmpty { MyMessageBundle.message("board.draft") }

    private companion object {
        const val WIDTH = 300
    }
}
