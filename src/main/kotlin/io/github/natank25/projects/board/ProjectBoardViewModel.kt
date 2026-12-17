package io.github.natank25.projects.board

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the board gets its data and remembers its choices; [ProjectsRepository][io.github.natank25.projects.ProjectsRepository] in the IDE. */
interface BoardSource {
    suspend fun projects(refresh: Boolean): List<ProjectSummary>
    suspend fun fields(projectId: String, refresh: Boolean): List<ProjectField>
    suspend fun views(projectId: String, refresh: Boolean): List<ProjectView>
    suspend fun items(projectId: String): List<ProjectItem>
    suspend fun setValue(projectId: String, itemId: String, fieldId: String, value: FieldValue?)
    fun rememberedProject(): String?
    fun rememberProject(projectId: String)
    fun rememberedField(projectId: String): String?
    fun rememberField(projectId: String, fieldId: String)
    fun rememberedLayout(projectId: String): ProjectLayout?
    fun rememberLayout(projectId: String, layout: ProjectLayout)
    fun rememberedColumns(projectId: String): List<String>?
    fun rememberColumns(projectId: String, fieldIds: List<String>?)
}

/** A column: one option of the field, or the items without one ([option] null). */
data class BoardColumn(val option: ProjectOption?, val items: List<ProjectItem>)

data class BoardState(
    val projects: List<ProjectSummary> = emptyList(),
    val project: ProjectSummary? = null,
    /** Every field of the project, in its order. */
    val fields: List<ProjectField> = emptyList(),
    /** The single-select field whose options are the columns. */
    val field: SingleSelectField? = null,
    val items: List<ProjectItem> = emptyList(),
    /** The project's saved views on GitHub; the table starts from the first table view's columns. */
    val views: List<ProjectView> = emptyList(),
    val layout: ProjectLayout = ProjectLayout.BOARD,
    /** The table's columns as chosen in the IDE (field ids); null: from GitHub's view. */
    val chosenColumns: List<String>? = null,
    val loading: Boolean = false,
    val error: GitHubApiError? = null,
    val query: String = "",
    /** "owner/name": show only items of this repository. Null shows all items. */
    val onlyRepository: String? = null,
) {
    /** The fields that can be the board's columns. */
    val columnFields: List<SingleSelectField> get() = fields.filterIsInstance<SingleSelectField>()

    /** The items the filter lets through, in the project's order. */
    val visibleItems: List<ProjectItem> get() = items.filter(::matches)

    /** The table's columns, title first. */
    val tableColumns: List<ProjectField> get() = ProjectTable.columns(fields, views, chosenColumns)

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
        if (onlyRepository != null && repository != null && !repository.equals(onlyRepository, ignoreCase = true)) return false
        val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val text = buildString {
            append(item.content.title.lowercase())
            numberOf(item)?.let { append(" #").append(it) }
            when (val content = item.content) {
                is ItemContent.IssueItem -> {
                    content.issue.labels.forEach { append(' ').append(it.name.lowercase()) }
                    content.issue.assignees.forEach { append(" @").append(it.login.lowercase()) }
                }
                is ItemContent.PullRequestItem -> content.author?.let { append(" @").append(it.login.lowercase()) }
                is ItemContent.DraftItem -> Unit
            }
        }
        return words.all { it in text }
    }

    companion object {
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

/** State of the project board: which project and field, the items, and moving items between columns. */
class ProjectBoardViewModel(private val scope: CoroutineScope, private val source: BoardSource) {
    private val _state = MutableStateFlow(BoardState())
    val state: StateFlow<BoardState> = _state.asStateFlow()

    private val _moveFailures = MutableSharedFlow<GitHubApiError>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A move or change GitHub refused; the item already has its previous value again. */
    val moveFailures: SharedFlow<GitHubApiError> = _moveFailures.asSharedFlow()

    private var loadJob: Job? = null

    /** Loads the projects and shows the remembered one (or the first). Also used to retry and refresh. */
    fun load(refresh: Boolean = false) = startLoad {
        val projects = source.projects(refresh)
        val project = projects.firstOrNull { it.id == (_state.value.project?.id ?: source.rememberedProject()) } ?: projects.firstOrNull()
        _state.update { it.copy(projects = projects, project = project) }
        if (project != null) loadProject(project, refresh)
        else _state.update { it.copy(fields = emptyList(), field = null, items = emptyList()) }
    }

    fun selectProject(project: ProjectSummary) {
        if (project.id == _state.value.project?.id) return
        source.rememberProject(project.id)
        _state.update { it.copy(project = project, fields = emptyList(), field = null, items = emptyList(), views = emptyList()) }
        startLoad { loadProject(project, refresh = false) }
    }

    /** Shows [field]'s options as the columns; the items already carry every field's value. */
    fun selectField(field: SingleSelectField) {
        val project = _state.value.project ?: return
        if (field.id == _state.value.field?.id) return
        source.rememberField(project.id, field.id)
        _state.update { it.copy(field = field) }
    }

    /** Board or table, remembered per project. */
    fun setLayout(layout: ProjectLayout) {
        val project = _state.value.project ?: return
        if (layout == _state.value.layout) return
        source.rememberLayout(project.id, layout)
        _state.update { it.copy(layout = layout) }
    }

    /** The table's columns (field ids, in order; the title stays first), remembered per project; null goes back to GitHub's view. */
    fun setTableColumns(fieldIds: List<String>?) {
        val project = _state.value.project ?: return
        source.rememberColumns(project.id, fieldIds)
        _state.update { it.copy(chosenColumns = fieldIds) }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setOnlyRepository(repository: String?) = _state.update { it.copy(onlyRepository = repository) }

    /** Moves the item to [optionId]'s column (null: no option) at once, and back if GitHub refuses. */
    fun move(itemId: String, optionId: String?) {
        val field = _state.value.field ?: return
        setValue(itemId, field.id, optionId?.let { FieldValue.SingleSelect(it) })
    }

    /** Sets the item's value in [fieldId] (null clears it) at once, and puts the old one back if GitHub refuses. */
    fun setValue(itemId: String, fieldId: String, value: FieldValue?) {
        val state = _state.value
        val project = state.project ?: return
        val item = state.items.firstOrNull { it.id == itemId } ?: return
        val previous = item.values[fieldId]
        if (previous == value) return
        setItemValue(itemId, fieldId, value)
        scope.launch {
            try {
                source.setValue(project.id, itemId, fieldId, value)
            } catch (e: GitHubApiException) {
                if (_state.value.project?.id == project.id) setItemValue(itemId, fieldId, previous)
                _moveFailures.emit(e.error)
            }
        }
    }

    private fun setItemValue(itemId: String, fieldId: String, value: FieldValue?) = _state.update { s ->
        s.copy(items = s.items.map { if (it.id == itemId) it.withValue(fieldId, value) else it })
    }

    private suspend fun loadProject(project: ProjectSummary, refresh: Boolean) {
        val (fields, views) = coroutineScope {
            val fields = async { source.fields(project.id, refresh) }
            val views = async { source.views(project.id, refresh) }
            fields.await() to views.await()
        }
        val choices = fields.filterIsInstance<SingleSelectField>()
        val field = choices.firstOrNull { it.id == (_state.value.field?.id ?: source.rememberedField(project.id)) }
            ?: choices.firstOrNull { it.name.equals(STATUS, ignoreCase = true) }
            ?: choices.firstOrNull()
        _state.update {
            it.copy(
                fields = fields, field = field, views = views,
                layout = source.rememberedLayout(project.id) ?: ProjectLayout.BOARD,
                chosenColumns = source.rememberedColumns(project.id),
            )
        }
        val items = source.items(project.id)
        _state.update { it.copy(items = items) }
    }

    private fun startLoad(block: suspend () -> Unit) {
        loadJob?.cancel()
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

    private companion object {
        const val STATUS = "Status"
    }
}
