package io.github.natank25.projects.board

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.ItemContent
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.api.model.SingleSelectField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    suspend fun fields(projectId: String, refresh: Boolean): List<SingleSelectField>
    suspend fun items(projectId: String, fieldName: String): List<ProjectItem>
    suspend fun setOption(projectId: String, itemId: String, fieldId: String, optionId: String?)
    fun rememberedProject(): String?
    fun rememberProject(projectId: String)
    fun rememberedField(projectId: String): String?
    fun rememberField(projectId: String, fieldId: String)
}

/** A column: one option of the field, or the items without one ([option] null). */
data class BoardColumn(val option: ProjectOption?, val items: List<ProjectItem>)

data class BoardState(
    val projects: List<ProjectSummary> = emptyList(),
    val project: ProjectSummary? = null,
    val fields: List<SingleSelectField> = emptyList(),
    val field: SingleSelectField? = null,
    val items: List<ProjectItem> = emptyList(),
    val loading: Boolean = false,
    val error: GitHubApiError? = null,
    val query: String = "",
    /** "owner/name": show only items of this repository. Null shows all items. */
    val onlyRepository: String? = null,
) {
    /** The items without an option first (only when there are some), then one column per option. */
    val columns: List<BoardColumn>
        get() {
            val selected = this.field ?: return emptyList()
            val visible = items.filter(::matches)
            val known = selected.options.map { it.id }.toSet()
            val unset = visible.filter { it.optionId == null || it.optionId !in known }
            val byOption = selected.options.map { option -> BoardColumn(option, visible.filter { it.optionId == option.id }) }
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

    /** A move GitHub refused; the item is already back in its column. */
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
        _state.update { it.copy(project = project, fields = emptyList(), field = null, items = emptyList()) }
        startLoad { loadProject(project, refresh = false) }
    }

    fun selectField(field: SingleSelectField) {
        val project = _state.value.project ?: return
        if (field.id == _state.value.field?.id) return
        source.rememberField(project.id, field.id)
        _state.update { it.copy(field = field) }
        startLoad { _state.update { it.copy(items = source.items(project.id, field.name)) } }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun setOnlyRepository(repository: String?) = _state.update { it.copy(onlyRepository = repository) }

    /** Moves the item to [optionId]'s column (null: no option) at once, and back if GitHub refuses. */
    fun move(itemId: String, optionId: String?) {
        val state = _state.value
        val project = state.project ?: return
        val field = state.field ?: return
        val previous = state.items.firstOrNull { it.id == itemId }?.optionId ?: if (state.items.none { it.id == itemId }) return else null
        if (previous == optionId) return
        setItemOption(itemId, optionId)
        scope.launch {
            try {
                source.setOption(project.id, itemId, field.id, optionId)
            } catch (e: GitHubApiException) {
                if (_state.value.project?.id == project.id) setItemOption(itemId, previous)
                _moveFailures.emit(e.error)
            }
        }
    }

    private fun setItemOption(itemId: String, optionId: String?) = _state.update { s ->
        s.copy(items = s.items.map { if (it.id == itemId) it.copy(optionId = optionId) else it })
    }

    private suspend fun loadProject(project: ProjectSummary, refresh: Boolean) {
        val fields = source.fields(project.id, refresh)
        val field = fields.firstOrNull { it.id == (_state.value.field?.id ?: source.rememberedField(project.id)) }
            ?: fields.firstOrNull { it.name.equals(STATUS, ignoreCase = true) }
            ?: fields.firstOrNull()
        _state.update { it.copy(fields = fields, field = field) }
        val items = if (field != null) source.items(project.id, field.name) else emptyList()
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
