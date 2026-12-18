package io.github.natank25.projects.board

import io.github.natank25.ui.LiveRefresh
import io.github.natank25.projects.ProjectItemsChangedListener
import io.github.natank25.issues.IssuesRepository
import com.intellij.openapi.ui.Messages
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.CollectionComboBoxModel
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.PopupHandler
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.SingleSelectField
import io.github.natank25.api.model.ViewLayout
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.projects.ProjectsRepository
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubAccountConfigurable
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import com.intellij.openapi.util.text.StringUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import java.awt.CardLayout
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BoxLayout
import javax.swing.DropMode
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ListSelectionModel
import javax.swing.Scrollable
import javax.swing.ScrollPaneConstants
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.TransferHandler
import javax.swing.event.DocumentEvent

/**
 * The project board tab: a GitHub Project's items in one column per option of a single-select field (normally
 * Status). Drag a card, or use "Move to", to change its option. Follows the repository selected in the GitHub
 * Issues tool window.
 */
class ProjectBoardPanel(private val project: Project, private val scope: CoroutineScope) : BorderLayoutPanel(), UiDataProvider {
    private val repository = project.service<ProjectsRepository>()
    private val properties = PropertiesComponent.getInstance(project)
    private var repo: RepoCoordinates? = null
    private var viewModel: ProjectBoardViewModel? = null
    private var viewModelScope: CoroutineScope? = null

    private val projectCombo = ComboBox<ProjectSummary>().apply { renderer = ProjectRenderer() }
    private val layoutCombo = ComboBox(ProjectLayout.entries.toTypedArray()).apply { renderer = LayoutRenderer() }
    private val fieldLabel = JBLabel(MyMessageBundle.message("board.field"))
    private val fieldCombo = ComboBox<SingleSelectField>().apply { renderer = FieldRenderer() }
    private val groupLabel = JBLabel(MyMessageBundle.message("board.group.by"))
    private val groupCombo = ComboBox<ProjectField?>().apply { renderer = GroupRenderer() }
    private val filterField = SearchTextField(false).apply {
        textEditor.emptyText.text = MyMessageBundle.message("board.filter.empty")
        textEditor.columns = 36
    }
    private val filterError = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground() }
    private val roadmapNote = JBLabel(MyMessageBundle.message("board.view.roadmap")).apply { foreground = NamedColorUtil.getInactiveTextColor() }
    private val viewTabs = JBTabbedPane()

    /** The current view: its settings row, then the board or table. It sits in the selected view's tab. */
    private val viewPanel = BorderLayoutPanel()

    /** Holds the view tabs, or [viewPanel] alone while there are none (loading, errors). */
    private val body = BorderLayoutPanel()
    private var viewTabsKey: List<Any?> = emptyList()
    private val saveLink = ActionLink(MyMessageBundle.message("board.view.save")) { viewModel?.save() }.apply {
        toolTipText = MyMessageBundle.message("board.view.save.tooltip")
    }
    private val discardLink = ActionLink(MyMessageBundle.message("board.view.discard")) { viewModel?.discard() }
    private val onlyRepository = JBCheckBox(MyMessageBundle.message("board.only.repository"), properties.getBoolean(ONLY_REPOSITORY_KEY))
    private val loadingLabel = JBLabel(AnimatedIcon.Default())
    private var updatingControls = false

    private val columnsPanel = ColumnsPanel()
    private val message = JBPanelWithEmptyText()
    private val cards = CardLayout()
    private val center = JPanel(cards)
    private var columnKey: List<String> = emptyList()

    /** Where the shown columns' widths are remembered: per project and columns field. */
    private var widthsKey: String? = null
    private val columnViews = mutableListOf<ColumnView>()
    private var selectedItemId: String? = null
    private val details = ItemDetailsPanel(
        onOpen = ::open,
        onClose = { selectItem(null) },
        onChange = { item, field, value -> viewModel?.setValue(item.id, field.id, value) },
    )
    private val tableView = ProjectTableView(
        properties,
        homeRepository = { repo?.fullName },
        onSelect = { selectedItemId = it?.id },
        onOpen = ::open,
        onColumnsChanged = { viewModel?.setTableColumns(it) },
        onSort = { viewModel?.toggleSort(it) },
        onValue = { item, field, value -> viewModel?.setValue(item.id, field.id, value) },
        onReorder = { item, afterId -> viewModel?.reorder(item.id, afterId) },
        rowPopup = popupGroup(),
        popupPlace = POPUP_PLACE,
    )

    val preferredFocus: JComponent get() = filterField.textEditor

    init {
        addToTop(projectRow())
        center.add(BorderLayoutPanel().apply {
            addToCenter(JBScrollPane(columnsPanel, ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED)
                .apply { border = JBUI.Borders.empty() })
            addToRight(details.component)
        }, BOARD)
        details.component.isVisible = false
        center.add(BorderLayoutPanel().apply {
            addToCenter(tableView.component)
            addToBottom(addLink(null).apply { border = JBUI.Borders.empty(4, 8) })
        }, TABLE)
        center.add(message, MESSAGE)
        viewPanel.addToTop(viewRow())
        viewPanel.addToCenter(center)
        body.addToCenter(viewPanel)
        addToCenter(body)
        showMessage(MyMessageBundle.message("board.loading"))

        projectCombo.addActionListener {
            if (!updatingControls) (projectCombo.selectedItem as? ProjectSummary)?.let { viewModel?.selectProject(it) }
        }
        layoutCombo.addActionListener {
            if (!updatingControls) (layoutCombo.selectedItem as? ProjectLayout)?.let { viewModel?.setLayout(it) }
        }
        fieldCombo.addActionListener {
            if (!updatingControls) (fieldCombo.selectedItem as? SingleSelectField)?.let { viewModel?.selectField(it) }
        }
        groupCombo.addActionListener {
            if (!updatingControls) viewModel?.setGroupBy((groupCombo.selectedItem as? ProjectField)?.id)
        }
        filterField.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                if (!updatingControls) viewModel?.setFilter(filterField.text)
            }
        })
        viewTabs.addChangeListener {
            if (updatingControls) return@addChangeListener
            val views = viewModel?.state?.value?.views ?: return@addChangeListener
            views.getOrNull(viewTabs.selectedIndex)?.let { viewModel?.selectView(it.id) }
        }
        onlyRepository.addActionListener {
            properties.setValue(ONLY_REPOSITORY_KEY, onlyRepository.isSelected)
            viewModel?.setOnlyRepository(onlyRepositoryName())
        }

        scope.launch(Dispatchers.EDT) {
            project.service<GitHubRepoContext>().selected.collect(::showRepository)
        }
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { _, _ ->
            scope.launch(Dispatchers.EDT) { viewModel?.load() }
        })
        project.messageBus.connect(scope).subscribe(ProjectItemsChangedListener.TOPIC, ProjectItemsChangedListener { projectId ->
            scope.launch(Dispatchers.EDT) { if (viewModel?.state?.value?.project?.id == projectId) viewModel?.load() }
        })
    }

    private fun row() = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4)))

    private fun projectRow(): JComponent = row().apply {
        add(JBLabel(MyMessageBundle.message("board.project")))
        add(projectCombo)
        add(ActionLink(MyMessageBundle.message("list.action.refresh")) { viewModel?.load(refresh = true) })
        add(ActionLink(MyMessageBundle.message("board.open.on.github")) {
            viewModel?.state?.value?.project?.let { BrowserUtil.browse(it.url) }
        })
        add(loadingLabel)
    }

    /** The view's own settings and Save / Discard, then the filter's error or the roadmap note. */
    private fun viewRow(): JComponent = JPanel(VerticalLayout(0)).apply {
        add(row().apply {
            add(JBLabel(MyMessageBundle.message("board.layout")))
            add(layoutCombo)
            add(fieldLabel)
            add(fieldCombo)
            add(groupLabel)
            add(groupCombo)
            add(filterField)
            add(onlyRepository)
            add(saveLink)
            add(discardLink)
        })
        add(row().apply {
            add(filterError)
            add(roadmapNote)
        })
    }

    private fun onlyRepositoryName(): String? = if (onlyRepository.isSelected) repo?.fullName else null

    private fun showRepository(newRepo: RepoCoordinates?) {
        viewModelScope?.cancel()
        viewModel = null
        repo = newRepo
        if (newRepo == null) {
            showMessage(MyMessageBundle.message("list.no.repository"))
            return
        }
        val childScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val model = ProjectBoardViewModel(childScope, RepositoryBoardSource(newRepo, repository, project.service<IssuesRepository>()))
        viewModelScope = childScope
        viewModel = model
        model.setOnlyRepository(onlyRepositoryName())
        childScope.launch(Dispatchers.EDT) { model.state.collect(::render) }
        LiveRefresh.install(this, childScope, model::refreshQuietly)
        childScope.launch(Dispatchers.EDT) {
            model.moveFailures.collect { notifyFailure(project, MyMessageBundle.message("board.move.failed"), it) }
        }
        childScope.launch(Dispatchers.EDT) {
            model.actionFailures.collect { failure ->
                val key = when (failure.action) {
                    ItemAction.ADD -> "board.add.failed"
                    ItemAction.ARCHIVE -> "board.archive.failed"
                    ItemAction.REMOVE -> "board.remove.failed"
                    ItemAction.CONVERT -> "board.convert.failed"
                }
                notifyFailure(project, MyMessageBundle.message(key), failure.error)
            }
        }
        childScope.launch(Dispatchers.EDT) {
            model.saveFailures.collect { notifyFailure(project, MyMessageBundle.message("board.view.save.failed"), it) }
        }
        model.load()
    }

    private fun render(state: BoardState) {
        updatingControls = true
        try {
            if ((projectCombo.model as? CollectionComboBoxModel<ProjectSummary>)?.items != state.projects) {
                projectCombo.model = CollectionComboBoxModel(state.projects)
            }
            projectCombo.selectedItem = state.project
            if ((fieldCombo.model as? CollectionComboBoxModel<SingleSelectField>)?.items != state.columnFields) {
                fieldCombo.model = CollectionComboBoxModel(state.columnFields)
            }
            fieldCombo.selectedItem = state.field
            layoutCombo.selectedItem = state.layout
            renderViews(state)
            val groupChoices: List<ProjectField?> = listOf<ProjectField?>(null) +
                state.fields.filter { ProjectTable.isShowable(it) && !ProjectTable.isTitle(it) }
            if ((groupCombo.model as? CollectionComboBoxModel<ProjectField?>)?.items != groupChoices) {
                groupCombo.model = CollectionComboBoxModel(groupChoices)
            }
            groupCombo.selectedItem = state.groupByField
            groupCombo.isVisible = state.layout == ProjectLayout.TABLE
            groupLabel.isVisible = groupCombo.isVisible
            val filter = state.settings?.filter.orEmpty()
            if (filterField.text != filter) filterField.text = filter
            filterError.text = state.filterError?.let { plainForSwing(MyMessageBundle.message("board.filter.error", it.toUserMessage())) }.orEmpty()
            filterError.isVisible = state.filterError != null
            roadmapNote.isVisible = state.view?.layout == ViewLayout.ROADMAP && state.layout == ProjectLayout.TABLE
            saveLink.isVisible = state.modified && state.viewId != ProjectViews.LOCAL_VIEW_ID
            saveLink.isEnabled = state.canSave
            saveLink.text = MyMessageBundle.message(if (state.saving) "board.view.saving" else "board.view.save")
            discardLink.isVisible = state.modified
            discardLink.isEnabled = !state.saving
            fieldCombo.isVisible = state.layout == ProjectLayout.BOARD && state.columnFields.size > 1
            fieldLabel.isVisible = fieldCombo.isVisible
        } finally {
            updatingControls = false
        }
        loadingLabel.isVisible = state.loading
        val error = state.error
        when {
            error != null -> showError(error)
            state.project == null && state.loading -> showMessage(MyMessageBundle.message("board.loading"))
            state.project == null -> showMessage(MyMessageBundle.message("board.no.projects", repo?.fullName.orEmpty()))
            state.layout == ProjectLayout.TABLE -> {
                tableView.update(state, selectedItemId)
                cards.show(center, TABLE)
            }
            state.field == null && state.loading -> showMessage(MyMessageBundle.message("board.loading"))
            state.field == null -> showMessage(MyMessageBundle.message("board.no.field"))
            else -> {
                renderColumns(state)
                showDetails()
                cards.show(center, BOARD)
            }
        }
    }

    /** One tab per view, a dot after the name of a changed one; the tab strip has no content of its own. */
    private fun renderViews(state: BoardState) {
        val key = state.views.map { Triple(it.id, it.name, state.isModified(it.id)) } + state.views.map { it.filter }
        if (key != viewTabsKey) {
            viewTabsKey = key
            viewTabs.removeAll()
            for (view in state.views) {
                val name = view.name.ifBlank { MyMessageBundle.message("board.view.local") }
                val title = if (state.isModified(view.id)) "$name \u2022" else name
                viewTabs.addTab(plainForSwing(title), null, BorderLayoutPanel(),
                    view.filter.takeIf { it.isNotBlank() }?.let { plainForSwing(MyMessageBundle.message("board.view.filter.tooltip", it)) })
            }
        }
        val index = state.views.indexOfFirst { it.id == state.viewId }
        if (index >= 0 && viewTabs.selectedIndex != index) viewTabs.selectedIndex = index
        // The tabs share one view panel: it moves into the selected tab; without tabs it stands alone.
        val host = if (state.views.isEmpty()) body else viewTabs.selectedComponent as? BorderLayoutPanel ?: body
        if (state.views.isEmpty() && viewTabs.parent === body) {
            body.removeAll()
            body.addToCenter(viewPanel)
        } else if (state.views.isNotEmpty() && viewTabs.parent !== body) {
            body.removeAll()
            body.addToCenter(viewTabs)
        }
        if (viewPanel.parent !== host) host.addToCenter(viewPanel)
        body.revalidate()
        body.repaint()
    }

    private fun showMessage(text: String) {
        message.emptyText.clear()
        message.emptyText.appendLine(text)
        cards.show(center, MESSAGE)
    }

    private fun showError(error: GitHubApiError) {
        val text = message.emptyText
        text.clear()
        if (error is GitHubApiError.MissingScopes) {
            text.appendLine(MyMessageBundle.message("board.scopes.title"))
            text.appendLine(MyMessageBundle.message("board.scopes.token"), SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
            text.appendLine(MyMessageBundle.message("board.scopes.gh"), SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
            text.appendLine(MyMessageBundle.message("board.open.settings"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, GitHubAccountConfigurable::class.java)
            }
        } else {
            text.appendLine(error.toUserMessage())
        }
        text.appendLine(MyMessageBundle.message("list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { viewModel?.load(refresh = true) }
        cards.show(center, MESSAGE)
    }

    private fun renderColumns(state: BoardState) {
        val columns = state.columns
        val fieldName = state.field?.name.orEmpty()
        val key = columns.map { "${it.option?.id}|${it.option?.name}|${it.option?.color}|${it.option?.description}" } + fieldName
        if (key != columnKey) {
            columnKey = key
            columnsPanel.removeAll()
            columnViews.clear()
            widthsKey = "$COLUMN_WIDTH_KEY.${state.project?.id}.${state.field?.id}"
            val widths = savedWidths()
            for (column in columns) {
                val view = ColumnView(column.option, fieldName, widths[widthId(column.option)] ?: COLUMN_WIDTH)
                columnViews += view
                columnsPanel.add(view.component)
                columnsPanel.add(ResizeHandle(view))
            }
            columnsPanel.revalidate()
            columnsPanel.repaint()
        }
        columns.zip(columnViews).forEach { (column, view) -> view.update(column.items, state.canReorder) }
        if (columns.none { column -> column.items.any { it.id == selectedItemId } }) selectedItemId = null
    }

    /** Selects the card (null: none) and shows it in the details panel. */
    private fun selectItem(itemId: String?) {
        selectedItemId = itemId
        if (itemId == null) columnViews.forEach { it.list.clearSelection() }
        showDetails()
    }

    private fun showDetails() {
        val state = viewModel?.state?.value
        val item = selectedItem()
        val visible = item != null && state?.layout == ProjectLayout.BOARD
        if (visible) details.show(item, state.fields.filter(FieldEditing::isEditable))
        if (details.component.isVisible != visible) {
            details.component.isVisible = visible
            details.component.parent?.revalidate()
        }
    }

    /** The view's visible fields that a card shows under its title: the project's own fields but the columns' one. */
    private fun cardFields(): List<ProjectField> {
        val state = viewModel?.state?.value ?: return emptyList()
        val byId = state.fields.associateBy { it.id }
        return state.settings?.columns.orEmpty().mapNotNull { byId[it] }
            .filter { FieldEditing.isEditable(it) && it.id != state.field?.id }.take(MAX_CARD_FIELDS)
    }

    /** "+ Add Item" under a column (new items get [optionId]) or the table (null). */
    private fun addLink(optionId: String?): ActionLink = ActionLink(MyMessageBundle.message("board.add.link")).apply {
        icon = AllIcons.General.Add
        addActionListener {
            val repo = repo ?: return@addActionListener
            val present = viewModel?.state?.value?.items.orEmpty().mapNotNullTo(HashSet()) { item ->
                when (val content = item.content) {
                    is ItemContent.IssueItem -> content.issue.id
                    is ItemContent.PullRequestItem -> content.id
                    is ItemContent.DraftItem -> null
                }
            }
            AddItemPopups.show(project, repo, scope, this, present,
                onDraft = { title, body -> viewModel?.addDraft(title, body, optionId) },
                onExisting = { viewModel?.addExisting(it.id, optionId) })
        }
    }

    private fun selectedItem(): ProjectItem? =
        selectedItemId?.let { id -> viewModel?.state?.value?.items?.firstOrNull { it.id == id } }

    private fun repoFor(nameWithOwner: String): RepoCoordinates? {
        val server = repo?.server ?: return null
        val parts = nameWithOwner.split('/', limit = 2).takeIf { it.size == 2 } ?: return null
        return RepoCoordinates(server, parts[0], parts[1])
    }

    private fun open(item: ProjectItem) {
        when (val content = item.content) {
            is ItemContent.IssueItem -> repoFor(content.repository)?.let { IssueEditorOpener.open(project, it, content.issue.number) }
            is ItemContent.PullRequestItem -> repoFor(content.repository)?.let { PullRequestEditorOpener.open(project, it, content.number) }
            is ItemContent.DraftItem -> viewModel?.state?.value?.project?.let { BrowserUtil.browse(it.url) }
        }
    }

    override fun uiDataSnapshot(sink: DataSink) {
        val content = selectedItem()?.content as? ItemContent.IssueItem ?: return
        val issueRepo = repoFor(content.repository) ?: return
        sink[IssueDataKeys.ISSUE] = content.issue
        sink[IssueDataKeys.REPO] = issueRepo
    }

    /** One column: header with the option's color, name and count, then the cards. */
    /** [width]: unscaled, dragged on the gap after the column. */
    private inner class ColumnView(val option: ProjectOption?, fieldName: String, var width: Int) {
        private val model = CollectionListModel<ProjectItem>()
        private val count = JBLabel().apply { foreground = NamedColorUtil.getInactiveTextColor() }
        private val transfer = CardTransferHandler(this)
        val list = JBList(model).apply {
            cellRenderer = BoardCardRenderer({ repo?.fullName }, { JBUI.scale(width) }, ::cardFields)
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            // Swing refuses drag and drop without a display (headless tests on CI)
            dragEnabled = !GraphicsEnvironment.isHeadless()
            dropMode = DropMode.ON
            transferHandler = transfer
            emptyText.text = MyMessageBundle.message("board.column.empty")
        }
        val component: JComponent

        init {
            val name = option?.name ?: MyMessageBundle.message("board.column.none", fieldName)
            val header = JBLabel(plainForSwing(name), option?.let { ColorIcon(10, it.color.toColor()) }, SwingConstants.LEADING).apply {
                putClientProperty("html.disable", true)
                font = JBUI.Fonts.label().asBold()
                option?.description?.let { toolTipText = "<html>${StringUtil.escapeXmlEntities(it)}</html>" }
            }
            val scroll = JBScrollPane(list).apply {
                border = JBUI.Borders.customLine(JBColor.border(), 1)
                viewport.transferHandler = transfer
            }
            component = BorderLayoutPanel().apply {
                addToTop(BorderLayoutPanel().apply {
                    isOpaque = false
                    border = JBUI.Borders.empty(6, 2)
                    addToLeft(header)
                    addToRight(count)
                })
                addToCenter(scroll)
                addToBottom(addLink(option?.id).apply { border = JBUI.Borders.empty(4, 2) })
                transferHandler = transfer
            }
            resize()
            list.addListSelectionListener { event ->
                if (event.valueIsAdjusting) return@addListSelectionListener
                val value = list.selectedValue ?: return@addListSelectionListener
                columnViews.filter { it !== this }.forEach { it.list.clearSelection() }
                selectItem(value.id)
            }
            list.addMouseListener(object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    if (!SwingUtilities.isRightMouseButton(e)) return
                    val index = list.locationToIndex(e.point)
                    if (index >= 0 && list.getCellBounds(index, index)?.contains(e.point) == true) list.selectedIndex = index
                }

                override fun mouseClicked(e: MouseEvent) {
                    if (e.clickCount == 2 && SwingUtilities.isLeftMouseButton(e)) list.selectedValue?.let(::open)
                }
            })
            list.addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_ENTER) list.selectedValue?.let(::open)
                }
            })
            PopupHandler.installPopupMenu(list, popupGroup(), POPUP_PLACE)
        }

        /** Takes [width]; the cards wrap their titles again. */
        fun resize() {
            val scaled = JBUI.scale(width)
            component.preferredSize = Dimension(scaled, JBUI.scale(200))
            component.minimumSize = Dimension(scaled, 0)
            component.maximumSize = Dimension(scaled, Int.MAX_VALUE)
            // The list caches its cells' heights; changing a list property makes it measure them again.
            list.fixedCellHeight = 0
            list.fixedCellHeight = -1
        }

        fun items(): List<ProjectItem> = model.items

        /** [reorderable]: drops go between cards (a line shows where), else onto the column. */
        fun update(items: List<ProjectItem>, reorderable: Boolean) {
            val mode = if (reorderable) DropMode.INSERT else DropMode.ON
            if (list.dropMode != mode) list.dropMode = mode
            if (model.items != items) {
                model.replaceAll(items)
                items.indexOfFirst { it.id == selectedItemId }.takeIf { it >= 0 }?.let { list.selectedIndex = it }
            }
            count.text = items.size.toString()
        }
    }

    /** A column's key among the saved widths: its option's id, "-" for the items without one. */
    private fun widthId(option: ProjectOption?) = option?.id ?: "-"

    private fun savedWidths(): Map<String, Int> = properties.getList(widthsKey ?: return emptyMap()).orEmpty().mapNotNull { entry ->
        val id = entry.substringBeforeLast('=')
        entry.substringAfterLast('=').toIntOrNull()?.coerceIn(MIN_COLUMN_WIDTH, MAX_COLUMN_WIDTH)?.let { id to it }
    }.toMap()

    private fun saveWidths() {
        val key = widthsKey ?: return
        val widths = savedWidths() + columnViews.associate { widthId(it.option) to it.width }
        properties.setList(key, widths.filterValues { it != COLUMN_WIDTH }.map { (id, width) -> "$id=$width" })
    }

    private fun resized(view: ColumnView) {
        view.resize()
        columnsPanel.revalidate()
        columnsPanel.repaint()
    }

    /** The gap after [view]'s column: drag it to make that column wider or narrower, double-click it for the default width. */
    private inner class ResizeHandle(private val view: ColumnView) : JComponent() {
        private var startX = 0
        private var startWidth = 0

        init {
            val gap = JBUI.scale(COLUMN_GAP)
            preferredSize = Dimension(gap, 0)
            minimumSize = Dimension(gap, 0)
            maximumSize = Dimension(gap, Int.MAX_VALUE)
            cursor = Cursor.getPredefinedCursor(Cursor.E_RESIZE_CURSOR)
            toolTipText = MyMessageBundle.message("board.column.resize.tooltip")
            val mouse = object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    startX = e.xOnScreen
                    startWidth = view.width
                }

                override fun mouseDragged(e: MouseEvent) {
                    val width = (startWidth + JBUI.unscale(e.xOnScreen - startX)).coerceIn(MIN_COLUMN_WIDTH, MAX_COLUMN_WIDTH)
                    if (width != view.width) {
                        view.width = width
                        resized(view)
                    }
                }

                override fun mouseReleased(e: MouseEvent) = saveWidths()

                override fun mouseClicked(e: MouseEvent) {
                    if (e.clickCount != 2 || !SwingUtilities.isLeftMouseButton(e)) return
                    view.width = COLUMN_WIDTH
                    resized(view)
                    saveWidths()
                }
            }
            addMouseListener(mouse)
            addMouseMotionListener(mouse)
        }
    }

    private inner class CardTransferHandler(private val column: ColumnView) : TransferHandler() {
        override fun getSourceActions(c: JComponent) = MOVE

        override fun createTransferable(c: JComponent): Transferable? =
            ((c as? JList<*>)?.selectedValue as? ProjectItem)?.let { ItemTransferable(it.id) }

        override fun canImport(support: TransferSupport) = support.isDataFlavorSupported(ITEM_FLAVOR)

        override fun importData(support: TransferSupport): Boolean {
            if (!canImport(support)) return false
            val itemId = support.transferable.getTransferData(ITEM_FLAVOR) as? String ?: return false
            val model = viewModel ?: return false
            if (!model.state.value.canReorder) {
                model.move(itemId, column.option?.id)
                return true
            }
            // Between two cards, or under the last one when dropped below the cards.
            val shown = column.items()
            val index = (support.dropLocation as? JList.DropLocation)?.index?.takeIf { support.component === column.list && it >= 0 } ?: shown.size
            val drop = ProjectOrder.drop(shown, itemId, index) ?: return true
            model.moveTo(itemId, column.option?.id, drop.afterId)
            return true
        }
    }

    private class ItemTransferable(private val itemId: String) : Transferable {
        override fun getTransferDataFlavors() = arrayOf(ITEM_FLAVOR)
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == ITEM_FLAVOR
        override fun getTransferData(flavor: DataFlavor): Any = itemId
    }

    private fun popupGroup(): ActionGroup = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("board.action.open")) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selectedItem() != null
            }

            override fun actionPerformed(e: AnActionEvent) {
                selectedItem()?.let(::open)
            }
        })
        add(MoveToGroup())
        addSeparator()
        add(itemAction("board.convert") { item ->
            if (item.content is ItemContent.DraftItem) { { viewModel?.convertDraft(item.id) } } else null
        })
        add(itemAction("board.archive") { item -> { viewModel?.archive(item.id) } })
        add(itemAction("board.remove") { item ->
            {
                val confirmed = Messages.showYesNoDialog(
                    project,
                    MyMessageBundle.message(if (item.content is ItemContent.DraftItem) "board.remove.confirm.draft" else "board.remove.confirm", plainForSwing(item.content.title)),
                    MyMessageBundle.message("board.remove.title"),
                    MyMessageBundle.message("board.remove"),
                    Messages.getCancelButton(),
                    Messages.getWarningIcon(),
                ) == Messages.YES
                if (confirmed) viewModel?.remove(item.id)
            }
        })
        addSeparator()
        ActionManager.getInstance().getAction("GHInPlace.IssueList.Popup")?.let(::add)
    }

    /** An action on the selected item; [perform] gives what to do, or null to hide the action for that item. */
    private fun itemAction(key: String, perform: (ProjectItem) -> (() -> Unit)?) = object : DumbAwareAction(MyMessageBundle.message(key)) {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabledAndVisible = selectedItem()?.let(perform) != null
        }

        override fun actionPerformed(e: AnActionEvent) {
            selectedItem()?.let(perform)?.invoke()
        }
    }

    /** "Move to" submenu: every column but the item's own. */
    private inner class MoveToGroup : ActionGroup(MyMessageBundle.message("board.move.to"), true), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun getChildren(e: AnActionEvent?): Array<AnAction> {
            val item = selectedItem() ?: return AnAction.EMPTY_ARRAY
            val field = viewModel?.state?.value?.field ?: return AnAction.EMPTY_ARRAY
            val current = item.optionId(field.id)?.takeIf { id -> field.options.any { it.id == id } }
            val targets: List<ProjectOption?> = listOf<ProjectOption?>(null) + field.options
            return targets.filter { it?.id != current }.map { option ->
                object : DumbAwareAction() {
                    init {
                        templatePresentation.setText(plainForSwing(option?.name ?: MyMessageBundle.message("board.column.none", field.name)), false)
                        templatePresentation.icon = option?.let { ColorIcon(10, it.color.toColor()) }
                    }

                    override fun actionPerformed(e: AnActionEvent) {
                        viewModel?.move(item.id, option?.id)
                    }
                }
            }.toTypedArray()
        }
    }

    /** Lays the columns out side by side, filling the height and scrolling sideways. */
    private class ColumnsPanel : JPanel(), Scrollable {
        init {
            layout = BoxLayout(this, BoxLayout.X_AXIS)
            border = JBUI.Borders.empty(4, 8)
        }

        override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
        override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = JBUI.scale(24)
        override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int) = visibleRect.width
        override fun getScrollableTracksViewportWidth() = (parent?.width ?: 0) > preferredSize.width
        override fun getScrollableTracksViewportHeight() = true
    }

    private class ProjectRenderer : ColoredListCellRenderer<ProjectSummary>() {
        override fun customizeCellRenderer(list: JList<out ProjectSummary>, value: ProjectSummary?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            append(value.title)
            append("  #${value.number}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
        }
    }

    private class LayoutRenderer : ColoredListCellRenderer<ProjectLayout>() {
        override fun customizeCellRenderer(list: JList<out ProjectLayout>, value: ProjectLayout?, index: Int, selected: Boolean, hasFocus: Boolean) {
            when (value) {
                ProjectLayout.BOARD -> append(MyMessageBundle.message("board.layout.board"))
                ProjectLayout.TABLE -> append(MyMessageBundle.message("board.layout.table"))
                null -> Unit
            }
        }
    }

    private inner class GroupRenderer : ColoredListCellRenderer<ProjectField?>() {
        override fun customizeCellRenderer(list: JList<out ProjectField?>, value: ProjectField?, index: Int, selected: Boolean, hasFocus: Boolean) {
            append(value?.name ?: MyMessageBundle.message("board.group.none"))
        }
    }

    private class FieldRenderer : ColoredListCellRenderer<SingleSelectField>() {
        override fun customizeCellRenderer(list: JList<out SingleSelectField>, value: SingleSelectField?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value?.let { append(it.name) }
        }
    }

    private companion object {
        const val BOARD = "board"
        const val TABLE = "table"
        const val MESSAGE = "message"
        const val COLUMN_WIDTH = 280
        const val MIN_COLUMN_WIDTH = 160
        const val MAX_COLUMN_WIDTH = 640
        const val COLUMN_WIDTH_KEY = "io.github.natank25.board.columnWidth"
        const val COLUMN_GAP = 10
        const val MAX_CARD_FIELDS = 3
        const val POPUP_PLACE = "GHInPlace.ProjectBoard.Popup"
        const val ONLY_REPOSITORY_KEY = "io.github.natank25.board.onlyRepository"
        val ITEM_FLAVOR = DataFlavor(DataFlavor.javaJVMLocalObjectMimeType + ";class=java.lang.String", "GitHub project item")
    }
}

/** [BoardSource] for one repository, through [ProjectsRepository]. */
internal class RepositoryBoardSource(
    private val repo: RepoCoordinates,
    private val repository: ProjectsRepository,
    private val issues: IssuesRepository,
) : BoardSource {
    override suspend fun setPosition(projectId: String, itemId: String, afterId: String?) = repository.setPosition(repo.server, projectId, itemId, afterId)
    override suspend fun addItem(projectId: String, contentId: String) = repository.addItem(repo.server, projectId, contentId)
    override suspend fun addDraft(projectId: String, title: String, body: String?) = repository.addDraft(repo.server, projectId, title, body)
    override suspend fun archiveItem(projectId: String, itemId: String) = repository.archiveItem(repo.server, projectId, itemId)
    override suspend fun deleteItem(projectId: String, itemId: String) = repository.deleteItem(repo.server, projectId, itemId)
    override suspend fun convertDraft(itemId: String) = repository.convertDraft(repo.server, itemId, issues.repositoryId(repo))
    override suspend fun projects(refresh: Boolean) = repository.projects(repo, refresh)
    override suspend fun fields(projectId: String, refresh: Boolean) = repository.fields(repo.server, projectId, refresh)
    override suspend fun views(projectId: String, refresh: Boolean) = repository.views(repo.server, projectId, refresh)
    override suspend fun items(projectId: String, query: String?) = repository.items(repo.server, projectId, query)
    override suspend fun updateView(projectId: String, viewId: String, update: ViewUpdate) =
        repository.updateView(repo.server, projectId, viewId, update.layout, update.filter, update.visibleFieldIds)
    override suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?) =
        repository.setValue(repo.server, projectId, itemId, fieldId, value)
    override fun rememberedProject() = repository.rememberedProject(repo)
    override fun rememberProject(projectId: String) = repository.rememberProject(repo, projectId)
    override fun rememberedView(projectId: String) = repository.rememberedView(projectId)
    override fun rememberView(projectId: String, viewId: String) = repository.rememberView(projectId, viewId)
    override fun localSettings(viewId: String) = LocalViewSettings.decode(repository.localViewSettings(viewId))
    override fun rememberLocalSettings(viewId: String, settings: LocalViewSettings) =
        repository.rememberLocalViewSettings(viewId, settings.encode())
}
