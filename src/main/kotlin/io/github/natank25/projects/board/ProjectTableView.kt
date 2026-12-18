package io.github.natank25.projects.board

import com.intellij.icons.AllIcons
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
import com.intellij.ui.awt.RelativePoint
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
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import javax.swing.DropMode
import javax.swing.TransferHandler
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

/** A row of the table: a group's header, or an item. */
internal sealed interface TableRow {
    data class Group(val group: ItemGroup, val field: ProjectField, val collapsed: Boolean) : TableRow
    data class Item(val item: ProjectItem) : TableRow
}

/**
 * The current view's items as a table: one column per field ([ProjectTable.columns]), rows grouped by the view's
 * group-by field (click a group to fold it), sorted by clicking a header (ascending, descending, none). Columns are
 * shown and hidden from the header's menu and reordered by dragging; those are view changes. Widths are the IDE's,
 * remembered per project.
 */
internal class ProjectTableView(
    private val properties: PropertiesComponent,
    private val homeRepository: () -> String?,
    private val onSelect: (ProjectItem?) -> Unit,
    private val onOpen: (ProjectItem) -> Unit,
    private val onColumnsChanged: (List<String>?) -> Unit,
    private val onSort: (String) -> Unit,
    private val onValue: (ProjectItem, ProjectField, FieldValue?) -> Unit,
    /** A row dragged to a new place: the item and the one it now follows (null: the top). */
    private val onReorder: (ProjectItem, String?) -> Unit,
    rowPopup: ActionGroup,
    popupPlace: String,
) {
    private val table = TableView<TableRow>(ListTableModel<TableRow>(arrayOf(), mutableListOf())).apply {
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
        autoResizeMode = JTable.AUTO_RESIZE_OFF
        tableHeader.reorderingAllowed = true
        emptyText.text = MyMessageBundle.message("board.column.empty")
        // Swing refuses drag and drop without a display (headless tests on CI)
        dragEnabled = !GraphicsEnvironment.isHeadless()
        dropMode = DropMode.INSERT_ROWS
    }
    val component: JComponent = JBScrollPane(table).apply { border = JBUI.Borders.empty() }

    private var projectId: String? = null
    private var shown: List<ProjectField> = emptyList()
    private var shownKey: Any? = null
    private var state: BoardState? = null
    private var selectedItemId: String? = null
    private var updating = false

    /** Folded groups, by group key ("" for the items without a value), until the tab closes. */
    private val collapsed = mutableSetOf<String>()

    /** Rows show the project's own order, ungrouped, so dragging one changes it. */
    private val reorderable: Boolean get() = state?.let { it.canReorder && it.groupByField == null } == true

    init {
        table.transferHandler = RowTransferHandler()
        table.selectionModel.addListSelectionListener { e ->
            if (!e.valueIsAdjusting && !updating) onSelect(selectedItem())
        }
        table.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isRightMouseButton(e)) return
                val row = table.rowAtPoint(e.point)
                if (row >= 0) table.setRowSelectionInterval(row, row)
            }

            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                when (val row = table.selectedObject) {
                    is TableRow.Group -> toggle(row)
                    is TableRow.Item -> if (e.clickCount == 2) {
                        // Double-click edits a value of the project's own fields, and opens the item elsewhere.
                        val column = table.columnAtPoint(e.point)
                        if (column >= 0 && FieldEditing.isEditable(fieldAt(column))) edit(row.item, column) else onOpen(row.item)
                    }
                    null -> Unit
                }
            }
        })
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), EDIT)
        table.actionMap.put(EDIT, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                val item = selectedItem() ?: return
                val column = currentColumn() ?: return
                if (FieldEditing.isEditable(fieldAt(column))) edit(item, column)
            }
        })
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, 0), CLEAR)
        table.actionMap.put(CLEAR, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                val item = selectedItem() ?: return
                val field = currentColumn()?.let(::fieldAt)?.takeIf(FieldEditing::isEditable) ?: return
                if (item.values[field.id] != null) onValue(item, field, null)
            }
        })
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), OPEN)
        table.actionMap.put(OPEN, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                when (val row = table.selectedObject) {
                    is TableRow.Group -> toggle(row)
                    is TableRow.Item -> onOpen(row.item)
                    null -> Unit
                }
            }
        })
        table.tableHeader.addMouseListener(object : MouseAdapter() {
            // Order and widths are read when the drag or resize ends, so the columns aren't rebuilt under the mouse.
            override fun mouseReleased(e: MouseEvent) {
                if (SwingUtilities.isLeftMouseButton(e)) columnsDragged()
            }

            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e) || e.clickCount != 1) return
                val column = table.tableHeader.columnAtPoint(e.point).takeIf { it >= 0 } ?: return
                onSort(shown[table.columnModel.getColumn(column).modelIndex].id)
            }
        })
        PopupHandler.installPopupMenu(table, rowPopup, popupPlace)
        PopupHandler.installPopupMenu(table.tableHeader, ColumnsGroup(), popupPlace)
    }

    fun update(state: BoardState, selectedItemId: String?) {
        this.state = state
        this.selectedItemId = selectedItemId
        updating = true
        try {
            val columns = state.tableColumns
            val sort = state.settings?.sort
            val rows = rows(state)
            val key = Triple(state.project?.id, columns, sort)
            if (key != shownKey) {
                if (state.project?.id != projectId) collapsed.clear()
                projectId = state.project?.id
                shown = columns
                shownKey = key
                table.setModelAndUpdateColumns(ListTableModel(columns.map { FieldColumn(it, sort?.takeIf { s -> s.fieldId == it.id }?.descending) }
                    .toTypedArray(), rows.toMutableList(), 0))
                applyWidths()
            } else if (table.listTableModel.items != rows) {
                table.listTableModel.items = rows.toMutableList()
            }
            val row = rows.indexOfFirst { it is TableRow.Item && it.item.id == selectedItemId }
            if (row >= 0) table.setRowSelectionInterval(row, row) else table.clearSelection()
        } finally {
            updating = false
        }
    }

    private inner class RowTransferHandler : TransferHandler() {
        override fun getSourceActions(c: JComponent) = if (reorderable) MOVE else NONE

        override fun createTransferable(c: JComponent): Transferable? = selectedItem()?.let { RowTransferable(it.id) }

        override fun canImport(support: TransferSupport) =
            reorderable && support.component === table && support.isDataFlavorSupported(ROW_FLAVOR)

        override fun importData(support: TransferSupport): Boolean {
            if (!canImport(support)) return false
            val itemId = support.transferable.getTransferData(ROW_FLAVOR) as? String ?: return false
            val shown = table.listTableModel.items.filterIsInstance<TableRow.Item>().map { it.item }
            val index = (support.dropLocation as? JTable.DropLocation)?.row?.takeIf { it >= 0 } ?: shown.size
            val drop = ProjectOrder.drop(shown, itemId, index) ?: return true
            shown.firstOrNull { it.id == itemId }?.let { onReorder(it, drop.afterId) }
            return true
        }
    }

    private class RowTransferable(private val itemId: String) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(ROW_FLAVOR)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == ROW_FLAVOR
        override fun getTransferData(flavor: DataFlavor): Any = itemId
    }

    private fun rows(state: BoardState): List<TableRow> {
        val items = state.visibleItems
        val field = state.groupByField ?: return items.map { TableRow.Item(it) }
        return ProjectTable.groups(items, field, DateFormats.texts).flatMap { group ->
            val folded = group.key.orEmpty() in collapsed
            listOf(TableRow.Group(group, field, folded)) + if (folded) emptyList() else group.items.map { TableRow.Item(it) }
        }
    }

    private fun toggle(row: TableRow.Group) {
        val key = row.group.key.orEmpty()
        if (!collapsed.remove(key)) collapsed += key
        state?.let { update(it, selectedItemId) }
    }

    private fun selectedItem(): ProjectItem? = (table.selectedObject as? TableRow.Item)?.item

    private fun fieldAt(viewColumn: Int): ProjectField = shown[table.columnModel.getColumn(viewColumn).modelIndex]

    /** The column last clicked or moved to with the arrow keys. */
    private fun currentColumn(): Int? = table.columnModel.selectionModel.leadSelectionIndex.takeIf { it in 0 until table.columnCount }

    /** The field's editor, just under the cell. */
    private fun edit(item: ProjectItem, viewColumn: Int) {
        val field = fieldAt(viewColumn)
        val rect = table.getCellRect(table.selectedRow, viewColumn, true)
        FieldEditorPopups.edit(item, field, table, RelativePoint(table, Point(rect.x, rect.y + rect.height))) { onValue(item, field, it) }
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
            shownKey = null
            state?.let { update(it, selectedItemId) }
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

    /** [descending]: null when the view isn't sorted by this column. */
    private inner class FieldColumn(private val field: ProjectField, descending: Boolean?) :
        ColumnInfo<TableRow, TableRow>(field.name + when (descending) { null -> ""; false -> " ↑"; true -> " ↓" }) {
        private val renderer = FieldRenderer(field)
        override fun valueOf(row: TableRow) = row
        override fun getRenderer(row: TableRow?): TableCellRenderer = renderer
    }

    private inner class FieldRenderer(private val field: ProjectField) : ColoredTableCellRenderer() {
        override fun customizeCellRenderer(table: JTable, value: Any?, selected: Boolean, hasFocus: Boolean, row: Int, column: Int) {
            when (value) {
                is TableRow.Group -> if (ProjectTable.isTitle(field)) group(value)
                is TableRow.Item -> item(value.item)
                else -> Unit
            }
        }

        private fun group(row: TableRow.Group) {
            icon = if (row.collapsed) AllIcons.General.ArrowRight else AllIcons.General.ArrowDown
            row.group.option?.let { append("● ", SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, it.color.toColor())) }
            append(row.group.title ?: MyMessageBundle.message("board.column.none", row.field.name), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
            append("  ${row.group.items.size}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }

        private fun item(item: ProjectItem) {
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
                    val s = this@ProjectTableView.state
                    val viewId = s?.viewId
                    e.presentation.isEnabled = viewId != null && s.settings?.columns != s.saved[viewId]?.columns
                }

                override fun actionPerformed(e: AnActionEvent) = onColumnsChanged(null)
            }
            return (toggles + Separator.getInstance() + reset).toTypedArray()
        }
    }

    private companion object {
        const val OPEN = "GHInPlace.ProjectTable.Open"
        const val EDIT = "GHInPlace.ProjectTable.Edit"
        val ROW_FLAVOR = DataFlavor(DataFlavor.javaJVMLocalObjectMimeType + ";class=java.lang.String", "Project table row")
        const val CLEAR = "GHInPlace.ProjectTable.Clear"
        const val WIDTHS_KEY = "io.github.natank25.board.widths"
        const val TITLE_WIDTH = 380
        const val COLUMN_WIDTH = 140
    }
}
