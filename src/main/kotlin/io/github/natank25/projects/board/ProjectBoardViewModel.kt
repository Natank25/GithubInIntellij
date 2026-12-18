package io.github.natank25.projects.board

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.ProjectView
import io.github.natank25.api.model.SingleSelectField
import io.github.natank25.api.model.ViewSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Where the project tab gets its data and remembers its choices; [ProjectsRepository][io.github.natank25.projects.ProjectsRepository] in the IDE. */
interface BoardSource {
    suspend fun projects(refresh: Boolean): List<ProjectSummary>
    suspend fun fields(projectId: String, refresh: Boolean): List<ProjectField>
    suspend fun views(projectId: String, refresh: Boolean): List<ProjectView>
    /** The items matching [query] (a view's filter; null or blank: all of them). */
    suspend fun items(projectId: String, query: String?): List<ProjectItem>
    suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?)
    suspend fun updateView(projectId: String, viewId: String, update: ViewUpdate)
    /** Puts the item after [afterId] in the project's order, at the top when null. */
    suspend fun setPosition(projectId: String, itemId: String, afterId: String?)
    suspend fun addItem(projectId: String, contentId: String): ProjectItem
    suspend fun addDraft(projectId: String, title: String, body: String?): ProjectItem
    suspend fun archiveItem(projectId: String, itemId: String)
    suspend fun deleteItem(projectId: String, itemId: String)
    /** Turns the draft into an issue of the tab's repository. */
    suspend fun convertDraft(itemId: String): ProjectItem
    fun rememberedProject(): String?
    fun rememberProject(projectId: String)
    fun rememberedView(projectId: String): String?
    fun rememberView(projectId: String, viewId: String)
    fun localSettings(viewId: String): LocalViewSettings?
    fun rememberLocalSettings(viewId: String, settings: LocalViewSettings)
}

/** Adding, archiving, removing or converting an item; reported with the error when GitHub refuses. */
enum class ItemAction { ADD, ARCHIVE, REMOVE, CONVERT }

data class ItemActionFailure(val action: ItemAction, val error: GitHubApiError)

/** A column: one option of the field, or the items without one ([option] null). */
data class BoardColumn(val option: ProjectOption?, val items: List<ProjectItem>)

data class BoardState(
    val projects: List<ProjectSummary> = emptyList(),
    val project: ProjectSummary? = null,
    /** Every field of the project, in its order. */
    val fields: List<ProjectField> = emptyList(),
    /** The project's views, in GitHub's order (one local view when it has none). */
    val views: List<ProjectView> = emptyList(),
    val viewId: String? = null,
    /** Each view's settings as saved (on GitHub, and in the IDE for what GitHub can't store). */
    val saved: Map<String, ViewSettings> = emptyMap(),
    /** Changed settings not saved yet, by view; kept until the tab closes. */
    val edits: Map<String, ViewSettings> = emptyMap(),
    /** The items matching the current view's filter, in the project's order. */
    val items: List<ProjectItem> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: GitHubApiError? = null,
    /** GitHub refused the current filter (or loading its items failed); shown under the filter. */
    val filterError: GitHubApiError? = null,
    /** "owner/name": show only items of this repository. Null shows all items. */
    val onlyRepository: String? = null,
) {
    val view: ProjectView? get() = views.firstOrNull { it.id == viewId }

    val settings: ViewSettings? get() = viewId?.let { edits[it] ?: saved[it] }

    fun isModified(viewId: String): Boolean = edits[viewId]?.let { it != saved[viewId] } == true

    val modified: Boolean get() = viewId?.let(::isModified) == true

    /** Whether Save can write the changes: the view is on GitHub. */
    val canSave: Boolean get() = modified && viewId != ProjectViews.LOCAL_VIEW_ID && !saving

    val layout: ProjectLayout get() = settings?.layout ?: ProjectLayout.BOARD

    /** The fields that can be the board's columns. */
    val columnFields: List<SingleSelectField> get() = fields.filterIsInstance<SingleSelectField>()

    /** The single-select field whose options are the board's columns: the view's, else [defaultColumnField]. */
    val field: SingleSelectField?
        get() = columnFields.firstOrNull { it.id == settings?.columnFieldId } ?: defaultColumnField

    /** The board's columns when the view names none: Status, else the first single-select field. */
    val defaultColumnField: SingleSelectField?
        get() = defaultColumnField(fields)

    /** The table's groups, if the view has them. */
    val groupByField: ProjectField?
        get() = settings?.groupByFieldId?.let { id -> fields.firstOrNull { it.id == id && ProjectTable.isShowable(it) && !ProjectTable.isTitle(it) } }

    /** The items shown, in the view's sort (the project's order without one). */
    /** Cards and rows show the project's own order, so dragging one up or down can change it: the view has no sort. */
    val canReorder: Boolean get() = settings != null && settings?.sort == null

    val visibleItems: List<ProjectItem> get() = ProjectTable.sorted(items.filter(::matches), fields, settings?.sort)

    /** The table's columns, title first. */
    val tableColumns: List<ProjectField> get() = ProjectTable.columns(fields, settings?.columns.orEmpty())

    /** The items without an option first (only when there are some), then one column per option. */
    val columns: List<BoardColumn>
        get() {
            val selected = this.field ?: return emptyList()
            val visible = visibleItems
            val known = selected.options.map { it.id }.toSet()
            val unset = visible.filter { it.optionId(selected.id).let { id -> id == null || id !in known } }
            val byOption = selected.options.map { option -> BoardColumn(option, visible.filter { it.optionId(selected.id) == option.id }) }
            return if (unset.isEmpty()) byOption else listOf(BoardColumn(null, unset)) + byOption
        }

    private fun matches(item: ProjectItem): Boolean {
        // Drafts have no repository; they stay visible.
        val repository = repositoryOf(item)
        return onlyRepository == null || repository == null || repository.equals(onlyRepository, ignoreCase = true)
    }

    companion object {
        private const val STATUS = "Status"

        /** The board's columns when a view names none, and where "Add to Project" puts a new item: Status, else the first single-select field. */
        fun defaultColumnField(fields: List<ProjectField>): SingleSelectField? {
            val columnFields = fields.filterIsInstance<SingleSelectField>()
            return columnFields.firstOrNull { it.name.equals(STATUS, ignoreCase = true) } ?: columnFields.firstOrNull()
        }

        fun repositoryOf(item: ProjectItem): String? = when (val content = item.content) {
            is ItemContent.IssueItem -> content.repository
            is ItemContent.PullRequestItem -> content.repository
            is ItemContent.DraftItem -> null
        }

        fun numberOf(item: ProjectItem): Int? = when (val content = item.content) {
            is ItemContent.IssueItem -> content.issue.number
            is ItemContent.PullRequestItem -> content.number
            is ItemContent.DraftItem -> null
        }
    }
}

/**
 * State of the project tab: the project, its views (each a board or a table, with its filter, columns, grouping
 * and sort), the items matching the current view's filter, and changes to views and items.
 */
class ProjectBoardViewModel(
    private val scope: CoroutineScope,
    private val source: BoardSource,
    private val filterDebounce: Duration = 400.milliseconds,
) {
    private val _state = MutableStateFlow(BoardState())
    val state: StateFlow<BoardState> = _state.asStateFlow()

    private val _moveFailures = MutableSharedFlow<GitHubApiError>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A move or change GitHub refused; the item already has its previous value again. */
    val moveFailures: SharedFlow<GitHubApiError> = _moveFailures.asSharedFlow()

    private val _saveFailures = MutableSharedFlow<GitHubApiError>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Saving a view failed; its changes are still there. */
    val saveFailures: SharedFlow<GitHubApiError> = _saveFailures.asSharedFlow()

    private val _actionFailures = MutableSharedFlow<ItemActionFailure>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Adding, archiving, removing or converting an item failed; a removed item is back already. */
    val actionFailures: SharedFlow<ItemActionFailure> = _actionFailures.asSharedFlow()

    /** Item changes started (and those not answered yet): a background refresh must not undo them. */
    private val changesStarted = AtomicLong()
    private val changesPending = AtomicInteger()

    /** Runs an item change sent to GitHub, after its optimistic update. */
    private fun mutation(block: suspend () -> Unit) {
        changesStarted.incrementAndGet()
        changesPending.incrementAndGet()
        scope.launch {
            try {
                block()
            } finally {
                changesPending.decrementAndGet()
            }
        }
    }

    /**
     * Reads the current filter's items again in the background (live refresh), keeping the projects, fields and
     * views. Skipped while loading or while item changes wait for GitHub, dropped if one started meanwhile or the
     * project or filter changed; a failure keeps the items.
     */
    fun refreshQuietly() {
        val state = _state.value
        val project = state.project ?: return
        if (state.loading || state.error != null || state.filterError != null || changesPending.get() > 0) return
        if (loadJob?.isActive == true || itemsJob?.isActive == true) return
        val filter = state.settings?.filter?.trim().orEmpty()
        val started = changesStarted.get()
        scope.launch {
            val items = try {
                source.items(project.id, filter.ifEmpty { null })
            } catch (e: GitHubApiException) {
                return@launch
            }
            val now = _state.value
            if (changesStarted.get() != started || changesPending.get() > 0 || now.loading) return@launch
            if (now.project?.id != project.id || now.settings?.filter?.trim().orEmpty() != filter) return@launch
            itemsByFilter.clear()
            itemsByFilter[filter] = items
            _state.update { it.copy(items = items) }
        }
    }

    private var loadJob: Job? = null
    @Volatile
    private var itemsJob: Job? = null

    /** Items already loaded for the current project, by filter (views with the same filter share them). */
    private val itemsByFilter = HashMap<String, List<ProjectItem>>()

    /** Loads the projects and shows the remembered one (or the first). Also used to retry and refresh. */
    fun load(refresh: Boolean = false) = startLoad {
        val projects = source.projects(refresh)
        val project = projects.firstOrNull { it.id == (_state.value.project?.id ?: source.rememberedProject()) } ?: projects.firstOrNull()
        _state.update { it.copy(projects = projects, project = project) }
        if (project != null) loadProject(project, refresh)
        else _state.update { it.copy(fields = emptyList(), views = emptyList(), viewId = null, items = emptyList()) }
    }

    fun selectProject(project: ProjectSummary) {
        if (project.id == _state.value.project?.id) return
        source.rememberProject(project.id)
        itemsByFilter.clear()
        _state.update {
            it.copy(project = project, fields = emptyList(), views = emptyList(), viewId = null, saved = emptyMap(), edits = emptyMap(),
                items = emptyList(), filterError = null)
        }
        startLoad { loadProject(project, refresh = false) }
    }

    fun selectView(viewId: String) {
        val state = _state.value
        val project = state.project ?: return
        if (viewId == state.viewId || state.views.none { it.id == viewId }) return
        source.rememberView(project.id, viewId)
        _state.update { it.copy(viewId = viewId) }
        showItems(delay = Duration.ZERO)
    }

    /** The view's filter, in GitHub's syntax; the items are loaded again after a pause in typing. */
    fun setFilter(filter: String) {
        if (filter == _state.value.settings?.filter) return
        edit { it.copy(filter = filter) }
        showItems(delay = filterDebounce)
    }

    /** Board or table, for the current view. */
    fun setLayout(layout: ProjectLayout) = edit { it.copy(layout = layout) }

    /** Shows [field]'s options as the board's columns; the items already carry every field's value. */
    fun selectField(field: SingleSelectField) {
        val state = _state.value
        // Picking the default for a view that names no field is no change.
        val unnamed = state.viewId?.let { state.saved[it] }?.columnFieldId == null && field == state.defaultColumnField
        edit { it.copy(columnFieldId = if (unnamed) null else field.id) }
    }

    /** Groups the table's rows by [fieldId], or not when null. */
    fun setGroupBy(fieldId: String?) = edit { it.copy(groupByFieldId = fieldId) }

    fun setSort(sort: ViewSort?) = edit { it.copy(sort = sort) }

    /** A click on [fieldId]'s header: ascending, descending, then unsorted. */
    fun toggleSort(fieldId: String) = edit { it.copy(sort = ProjectViews.nextSort(it.sort, fieldId)) }

    /** The table's columns (field ids, in order; the title stays first); null goes back to the saved ones. */
    fun setTableColumns(fieldIds: List<String>?) {
        val state = _state.value
        val saved = state.viewId?.let { state.saved[it] } ?: return
        edit { it.copy(columns = if (fieldIds == null) saved.columns else ProjectTable.withTitle(state.fields, fieldIds)) }
    }

    /** Back to the view's saved settings. */
    fun discard() {
        val state = _state.value
        val viewId = state.viewId ?: return
        val filterChanged = state.edits[viewId]?.filter != state.saved[viewId]?.filter
        _state.update { it.copy(edits = it.edits - viewId) }
        if (filterChanged) showItems(delay = Duration.ZERO)
    }

    /** Saves the view: filter, layout and columns on GitHub, the rest in the IDE. Changes stay if it fails. */
    fun save() {
        val state = _state.value
        val project = state.project ?: return
        val view = state.view ?: return
        val current = state.settings ?: return
        val saved = state.saved[view.id] ?: return
        if (!state.canSave) return
        _state.update { it.copy(saving = true) }
        mutation {
            try {
                val update = ProjectViews.update(saved, current)
                if (update != null) source.updateView(project.id, view.id, update)
                source.rememberLocalSettings(view.id, current.local)
                _state.update { s ->
                    s.copy(
                        views = if (update == null) s.views else s.views.map { if (it.id == view.id) ProjectViews.applied(it, update) else it },
                        saved = s.saved + (view.id to current),
                        edits = if (s.edits[view.id] == current) s.edits - view.id else s.edits,
                        saving = false,
                    )
                }
            } catch (e: GitHubApiException) {
                _state.update { it.copy(saving = false) }
                _saveFailures.emit(e.error)
            }
        }
    }

    fun setOnlyRepository(repository: String?) = _state.update { it.copy(onlyRepository = repository) }

    /** Moves the item to [optionId]'s column (null: no option) at once, and back if GitHub refuses. */
    fun move(itemId: String, optionId: String?) {
        val field = _state.value.field ?: return
        setValue(itemId, field.id, optionId?.let { FieldValue.SingleSelect(it) })
    }

    /** Puts the item after [afterId] in the project's order (the top when null), at once; back if GitHub refuses. */
    fun reorder(itemId: String, afterId: String?) = place(itemId, afterId, null)

    /** Moves the item to [optionId]'s column (null: no value), after [afterId] in the project's order. */
    fun moveTo(itemId: String, optionId: String?, afterId: String?) {
        val field = _state.value.field ?: return
        place(itemId, afterId, field.id to optionId?.let { FieldValue.SingleSelect(it) })
    }

    private fun place(itemId: String, afterId: String?, value: Pair<String, FieldValue?>?) {
        val state = _state.value
        val project = state.project ?: return
        if (!state.canReorder) return
        val item = state.items.firstOrNull { it.id == itemId } ?: return
        val reordered = ProjectOrder.moved(state.items, itemId, afterId)
        val orderChanges = reordered.map { it.id } != state.items.map { it.id }
        val previousValue = value?.let { item.values[it.first] }
        val valueChanges = value != null && previousValue != value.second
        if (!orderChanges && !valueChanges) return
        val previousAbove = ProjectOrder.above(state.items, itemId)
        if (orderChanges) {
            itemsByFilter.replaceAll { _, items -> ProjectOrder.moved(items, itemId, afterId) }
            _state.update { s -> s.copy(items = ProjectOrder.moved(s.items, itemId, afterId)) }
        }
        if (valueChanges) setItemValue(itemId, value.first, value.second)
        mutation {
            try {
                if (orderChanges) source.setPosition(project.id, itemId, afterId)
                if (valueChanges) source.setValue(project.id, itemId, value.first, value.second)
            } catch (e: GitHubApiException) {
                if (_state.value.project?.id == project.id) {
                    if (orderChanges) {
                        itemsByFilter.replaceAll { _, items -> ProjectOrder.moved(items, itemId, previousAbove) }
                        _state.update { s -> s.copy(items = ProjectOrder.moved(s.items, itemId, previousAbove)) }
                    }
                    if (valueChanges) setItemValue(itemId, value.first, previousValue)
                }
                _moveFailures.emit(e.error)
            }
        }
    }

    /** Sets the item's value in [fieldId] (null clears it) at once, and puts the old one back if GitHub refuses. */
    fun setValue(itemId: String, fieldId: String, value: FieldValue?) {
        val state = _state.value
        val project = state.project ?: return
        val item = state.items.firstOrNull { it.id == itemId } ?: return
        val previous = item.values[fieldId]
        if (previous == value) return
        setItemValue(itemId, fieldId, value)
        mutation {
            try {
                source.setValue(project.id, itemId, fieldId, value)
            } catch (e: GitHubApiException) {
                if (_state.value.project?.id == project.id) setItemValue(itemId, fieldId, previous)
                _moveFailures.emit(e.error)
            }
        }
    }

    /** Adds an issue or pull request (node id [contentId]), in [optionId]'s column of the board's field when given. */
    fun addExisting(contentId: String, optionId: String? = null) = add(optionId) { project -> source.addItem(project, contentId) }

    /** Adds a draft issue, in [optionId]'s column of the board's field when given. */
    fun addDraft(title: String, body: String?, optionId: String? = null) = add(optionId) { project -> source.addDraft(project, title, body) }

    /** Archives the item: it leaves the views at once and comes back if GitHub refuses. */
    fun archive(itemId: String) = takeOut(itemId, ItemAction.ARCHIVE) { project -> source.archiveItem(project, itemId) }

    /** Removes the item from the project: it leaves at once and comes back if GitHub refuses. */
    fun remove(itemId: String) = takeOut(itemId, ItemAction.REMOVE) { project -> source.deleteItem(project, itemId) }

    /** Turns a draft into an issue; the item then shows the issue. */
    fun convertDraft(itemId: String) {
        val project = _state.value.project ?: return
        if (_state.value.items.none { it.id == itemId && it.content is ItemContent.DraftItem }) return
        scope.launch {
            try {
                val converted = source.convertDraft(itemId)
                if (_state.value.project?.id == project.id) replaceItem(converted)
            } catch (e: GitHubApiException) {
                _actionFailures.emit(ItemActionFailure(ItemAction.CONVERT, e.error))
            }
        }
    }

    private fun add(optionId: String?, create: suspend (projectId: String) -> ProjectItem) {
        val project = _state.value.project ?: return
        val field = _state.value.field
        mutation {
            try {
                var item = create(project.id)
                if (optionId != null && field != null && item.optionId(field.id) != optionId) {
                    val value = FieldValue.SingleSelect(optionId)
                    source.setValue(project.id, item.id, field.id, value)
                    item = item.withValue(field.id, value)
                }
                if (_state.value.project?.id == project.id) replaceItem(item)
            } catch (e: GitHubApiException) {
                _actionFailures.emit(ItemActionFailure(ItemAction.ADD, e.error))
            }
        }
    }

    /** Puts [item] in place of the one with its id, or last (where GitHub adds items). Other filters' lists are dropped: they may or may not hold it. */
    private fun replaceItem(item: ProjectItem) {
        val filter = _state.value.settings?.filter?.trim().orEmpty()
        _state.update { s ->
            val items = if (s.items.any { it.id == item.id }) s.items.map { if (it.id == item.id) item else it } else s.items + item
            s.copy(items = items)
        }
        itemsByFilter.clear()
        itemsByFilter[filter] = _state.value.items
    }

    private fun takeOut(itemId: String, action: ItemAction, call: suspend (projectId: String) -> Unit) {
        val state = _state.value
        val project = state.project ?: return
        val index = state.items.indexOfFirst { it.id == itemId }.takeIf { it >= 0 } ?: return
        val item = state.items[index]
        itemsByFilter.replaceAll { _, items -> items.filterNot { it.id == itemId } }
        _state.update { s -> s.copy(items = s.items.filterNot { it.id == itemId }) }
        mutation {
            try {
                call(project.id)
            } catch (e: GitHubApiException) {
                if (_state.value.project?.id == project.id) {
                    _state.update { s ->
                        if (s.items.any { it.id == itemId }) s
                        else s.copy(items = s.items.toMutableList().apply { add(index.coerceAtMost(size), item) })
                    }
                    itemsByFilter.clear()
                    itemsByFilter[_state.value.settings?.filter?.trim().orEmpty()] = _state.value.items
                }
                _actionFailures.emit(ItemActionFailure(action, e.error))
            }
        }
    }

    /** The item changes in every loaded filter's list; it stays in a filter it no longer matches until the next load. */
    private fun setItemValue(itemId: String, fieldId: String, value: FieldValue?) {
        fun List<ProjectItem>.changed() = map { if (it.id == itemId) it.withValue(fieldId, value) else it }
        itemsByFilter.replaceAll { _, items -> items.changed() }
        _state.update { s -> s.copy(items = s.items.changed()) }
    }

    /** Changes the current view's settings; a change back to the saved ones is no change. */
    private fun edit(change: (ViewSettings) -> ViewSettings) = _state.update { s ->
        val viewId = s.viewId ?: return@update s
        val changed = change(s.settings ?: return@update s)
        s.copy(edits = if (changed == s.saved[viewId]) s.edits - viewId else s.edits + (viewId to changed))
    }

    /** Shows the items of the current view's filter: at once when loaded, else after [delay]. */
    private fun showItems(delay: Duration) {
        itemsJob?.cancel()
        val project = _state.value.project ?: return
        val filter = _state.value.settings?.filter?.trim().orEmpty()
        itemsByFilter[filter]?.let { items ->
            _state.update { it.copy(items = items, filterError = null) }
            return
        }
        itemsJob = scope.launch {
            delay(delay)
            _state.update { it.copy(loading = true) }
            try {
                loadItems(project, filter)
                _state.update { it.copy(loading = false) }
            } catch (e: CancellationException) {
                // Cancelled by another view or filter: stop loading, unless a newer read took over and will.
                val current = itemsJob
                if (current == null || current === coroutineContext.job || !current.isActive) {
                    _state.update { it.copy(loading = false) }
                }
                throw e
            } catch (e: GitHubApiException) {
                _state.update { it.copy(loading = false, items = emptyList(), filterError = e.error) }
            }
        }
    }

    private suspend fun loadItems(project: ProjectSummary, filter: String) {
        val items = source.items(project.id, filter.ifEmpty { null })
        itemsByFilter[filter] = items
        if (_state.value.project?.id == project.id && _state.value.settings?.filter?.trim().orEmpty() == filter) {
            _state.update { it.copy(items = items, filterError = null) }
        }
    }

    private suspend fun loadProject(project: ProjectSummary, refresh: Boolean) {
        val (fields, githubViews) = coroutineScope {
            val fields = async { source.fields(project.id, refresh) }
            val views = async { source.views(project.id, refresh) }
            fields.await() to views.await()
        }
        val views = githubViews.ifEmpty { listOf(ProjectViews.localView()) }
        val saved = views.associate { it.id to ViewSettings.of(it, source.localSettings(it.id)) }
        val viewId = views.firstOrNull { it.id == (_state.value.viewId ?: source.rememberedView(project.id)) }?.id ?: views.first().id
        // Every load reads the items again (refresh, retry, an issue changed elsewhere).
        itemsByFilter.clear()
        _state.update { s ->
            s.copy(fields = fields, views = views, viewId = viewId, saved = saved, edits = s.edits.filterKeys { it in saved })
        }
        val filter = _state.value.settings?.filter?.trim().orEmpty()
        try {
            loadItems(project, filter)
        } catch (e: GitHubApiException) {
            if (filter.isEmpty()) throw e
            _state.update { it.copy(items = emptyList(), filterError = e.error) }
        }
    }

    private fun startLoad(block: suspend () -> Unit) {
        loadJob?.cancel()
        itemsJob?.cancel()
        loadJob = scope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                block()
                _state.update { it.copy(loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubApiException) {
                _state.update { it.copy(loading = false, error = e.error) }
            }
        }
    }
}
