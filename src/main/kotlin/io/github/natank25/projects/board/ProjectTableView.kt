package io.github.natank25.projects.board

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.ui.ColoredTableCellRenderer
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.table.TableView
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.ColumnInfo
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.ListTableModel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.projects.board.BoardState.Companion.numberOf
import io.github.natank25.projects.board.BoardState.Companion.repositoryOf
import io.github.natank25.ui.DateFormats
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.JComponent
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.table.TableCellRenderer

/**
 * The project's items as a table: one column per field ([ProjectTable.columns]), sortable by clicking a header,
 * columns shown and hidden from the header's menu, reordered by dragging and resized. Order and widths are
 * remembered per project.
 */
internal class ProjectTableView(
    private val properties: PropertiesComponent,
    private val homeRepository: () -> String?,
    private val onSelect: (ProjectItem?) -> Unit,
    private val onOpen: (ProjectItem) -> Unit,
    private val onColumnsChanged: (List<String>?) -> Unit,
    rowPopup: ActionGroup,
    popupPlace: String,
) {
    private val table = TableView<ProjectItem>(ListTableModel<ProjectItem>(arrayOf(), mutableListOf())).apply {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        tableHeader.reorderingAllowed = true
        emptyText.text = MyMessageBundle.message("board.column.empty")
    }
    val component: JComponent = JBScrollPane(table).apply { border = JBUI.Borders.empty() }

    private var projectId: String? = null
    private var shown: List<ProjectField> = emptyList()
    private var state: BoardState? = null
    private var updating = false

    init {
        table.selectionModel.addListSelectionListener { e ->
            if (!e.valueIsAdjusting && !updating) onSelect(table.selectedObject)
        }
        table.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isRightMouseButton(e)) return
                val row = table.rowAtPoint(e.point)
                if (row >= 0) table.setRowSelectionInterval(row, row)
            }

            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) table.selectedObject?.let(onOpen)
            }
        })
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), OPEN)
        table.actionMap.put(OPEN, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                table.selectedObject?.let(onOpen)
            }
        })
        // Order and widths are read when the drag or resize ends, so the columns aren't rebuilt under the mouse.
        table.tableHeader.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) columnsDragged()
            }
        })
        PopupHandler.installPopupMenu(table, rowPopup, popupPlace)
        PopupHandler.installPopupMenu(table.tableHeader, ColumnsGroup(), popupPlace)
    }

    fun update(state: BoardState, selectedItemId: String?) {
        this.state = state
        updating = true
        try {
            val columns = state.tableColumns
            if (columns != shown || state.project?.id != projectId) {
                projectId = state.project?.id
                shown = columns
                table.setModelAndUpdateColumns(ListTableModel(columns.map(::FieldColumn).toTypedArray(), state.visibleItems.toMutableList(), 0)
                    .apply { isSortable = true })
                applyWidths()
            } else if (table.listTableModel.items != state.visibleItems) {
                table.listTableModel.items = state.visibleItems.toMutableList()
            }
            val row = table.listTableModel.items.indexOfFirst { it.id == selectedItemId }
            if (row >= 0) table.convertRowIndexToView(row).takeIf { it >= 0 }?.let { table.setRowSelectionInterval(it, it) }
            else table.clearSelection()
        } finally {
            updating = false
        }
    }

    private fun columnsDragged() {
        saveWidths()
        val order = (0 until table.columnCount).map { shown[table.columnModel.getColumn(it).modelIndex] }
        if (order == shown) return
        val ids = order.filterNot(ProjectTable::isTitle).map { it.id }
        if (ids != shown.drop(1).map { it.id }) {
            onColumnsChanged(ids)
        } else {
            // Only the title moved; it stays first.
            shown = emptyList()
            state?.let { update(it, table.selectedObject?.id) }
        }
    }

    private fun widthKey() = "$WIDTHS_KEY.$projectId"

    private fun applyWidths() {
        val saved = properties.getList(widthKey()).orEmpty().mapNotNull { entry ->
            entry.substringBeforeLast('=').takeIf { it.isNotEmpty() }?.let { id -> entry.substringAfterLast('=').toIntOrNull()?.let { id to it } }
        }.toMap()
        for (i in 0 until table.columnCount) {
            val field = shown[table.columnModel.getColumn(i).modelIndex]
            table.columnModel.getColumn(i).preferredWidth = saved[field.id]
                ?: JBUI.scale(if (ProjectTable.isTitle(field)) TITLE_WIDTH else COLUMN_WIDTH)
        }
    }

    private fun saveWidths() {
        val old = properties.getList(widthKey()).orEmpty().associate { it.substringBeforeLast('=') to it.substringAfterLast('=') }
        val now = (0 until table.columnCount).associate {
            val column = table.columnModel.getColumn(it)
            shown[column.modelIndex].id to column.width.toString()
        }
        properties.setList(widthKey(), (old + now).map { (id, width) -> "$id=$width" })
    }

    private inner class FieldColumn(private val field: ProjectField) : ColumnInfo<ProjectItem, ProjectItem>(field.name) {
        private val renderer = FieldRenderer(field)
        override fun valueOf(item: ProjectItem) = item
        override fun getComparator(): Comparator<ProjectItem> = ProjectTable.comparator(field)
        override fun getRenderer(item: ProjectItem?): TableCellRenderer = renderer
    }

    private inner class FieldRenderer(private val field: ProjectField) : ColoredTableCellRenderer() {
        override fun customizeCellRenderer(table: JTable, value: Any?, selected: Boolean, hasFocus: Boolean, row: Int, column: Int) {
            val item = value as? ProjectItem ?: return
            when {
                ProjectTable.isTitle(field) -> {
                    icon = item.icon()
                    append(item.content.title)
                    numberOf(item)?.let { append("  #$it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                    repositoryOf(item)?.takeIf { !it.equals(homeRepository(), ignoreCase = true) }
                        ?.let { append("  $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                }
                field is ProjectField.SingleSelect -> {
                    val optionId = (item.values[field.id] as? FieldValue.SingleSelect)?.optionId
                    field.options.firstOrNull { it.id == optionId }?.let {
                        icon = ColorIcon(JBUI.scale(10), it.color.toColor())
                        append(it.name)
                    }
                }
                else -> append(ProjectTable.text(item, field, DateFormats.texts))
            }
        }
    }

    /** The header's menu: a check for each field the table can show, then "Reset Columns". */
    private inner class ColumnsGroup : ActionGroup(), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun getChildren(e: AnActionEvent?): Array<AnAction> {
            val state = state ?: return AnAction.EMPTY_ARRAY
            val current = state.tableColumns
            val toggles = ProjectTable.available(state.fields).drop(1).map { field ->
                object : DumbAwareToggleAction() {
                    init {
                        templatePresentation.setText(field.name, false)
                    }

                    override fun getActionUpdateThread() = ActionUpdateThread.EDT
                    override fun isSelected(e: AnActionEvent) = current.any { it.id == field.id }
                    override fun setSelected(e: AnActionEvent, state: Boolean) {
                        val ids = current.drop(1).map { it.id }
                        onColumnsChanged(if (state) ids + field.id else ids - field.id)
                    }
                }
            }
            val reset = object : DumbAwareAction(MyMessageBundle.message("board.table.reset")) {
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
                override fun update(e: AnActionEvent) {
                    e.presentation.isEnabled = this@ProjectTableView.state?.chosenColumns != null
                }

                override fun actionPerformed(e: AnActionEvent) = onColumnsChanged(null)
            }
            return (toggles + Separator.getInstance() + reset).toTypedArray()
        }
    }

    private companion object {
        const val OPEN = "GHInPlace.ProjectTable.Open"
        const val WIDTHS_KEY = "io.github.natank25.board.widths"
        const val TITLE_WIDTH = 380
        const val COLUMN_WIDTH = 140
    }
}
