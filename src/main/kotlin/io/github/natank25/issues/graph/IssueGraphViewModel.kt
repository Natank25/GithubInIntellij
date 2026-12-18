package io.github.natank25.issues.graph

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.IssuesWithRelations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the hierarchy and the graph show. */
data class IssueGraphOptions(
    /** Read only open issues; closed ones still appear when an open issue is related to them. */
    val openOnly: Boolean = true,
    val showSubIssues: Boolean = true,
    val showBlocking: Boolean = true,
    /** The graph also shows issues without relations. */
    val showUnrelated: Boolean = false,
    /** Only the issues related, directly or not, to this one. */
    val focus: IssueKey? = null,
) {
    val kinds: Set<EdgeKind>
        get() = buildSet {
            if (showSubIssues) add(EdgeKind.PARENT)
            if (showBlocking) add(EdgeKind.BLOCKS)
        }
}

data class IssueGraphState(
    val graph: IssueGraph? = null,
    val truncated: Boolean = false,
    val options: IssueGraphOptions = IssueGraphOptions(),
    /** The graph's layout for [options]. */
    val layout: GraphLayout = GraphLayout.EMPTY,
    /** The hierarchy's top issues for [options]. */
    val roots: List<IssueKey> = emptyList(),
    val selected: IssueKey? = null,
    val loading: Boolean = false,
    val error: GitHubApiError? = null,
    /** The server has no sub-issues or dependencies (older GitHub Enterprise). */
    val unsupported: Boolean = false,
)

/** What the views show of [graph] with [options]. No Swing. */
object IssueGraphView {
    fun edges(graph: IssueGraph, options: IssueGraphOptions): List<GraphEdge> {
        val kinds = options.kinds
        val focused = options.focus?.let { graph.connected(it, kinds) }
        return graph.edges.filter { it.kind in kinds && (focused == null || it.from in focused) }
    }

    fun nodes(graph: IssueGraph, options: IssueGraphOptions): Set<IssueKey> {
        options.focus?.let { return graph.connected(it, options.kinds).filterTo(LinkedHashSet()) { it in graph.nodes } }
        val related = edges(graph, options).flatMapTo(LinkedHashSet()) { listOf(it.from, it.to) }
        return if (options.showUnrelated) related + graph.nodes.keys else related
    }

    /** The hierarchy's top issues; with a focus, the top of the focused issue's hierarchy. */
    fun roots(graph: IssueGraph, options: IssueGraphOptions): List<IssueKey> {
        val focus = options.focus ?: return graph.hierarchyRoots()
        val top = graph.pathFromRoot(focus).first()
        return if (graph.children(top).isEmpty() && top == focus) emptyList() else listOf(top)
    }

    fun layout(graph: IssueGraph, options: IssueGraphOptions): GraphLayout =
        IssueGraphLayout.layout(nodes(graph, options), edges(graph, options))
}

/**
 * A repository's issues and their relations for the "Issue Graph" tab: read with [load], shown as a hierarchy and
 * a graph. The selection is shared by both views. No Swing.
 */
class IssueGraphViewModel(
    private val scope: CoroutineScope,
    private val load: suspend (openOnly: Boolean) -> IssuesWithRelations,
) {
    private val _state = MutableStateFlow(IssueGraphState())
    val state: StateFlow<IssueGraphState> = _state.asStateFlow()

    private var job: Job? = null
    private var layoutJob: Job? = null

    fun refresh() = read(quiet = false)

    /** Reads again without the loading state; skipped while a read runs. */
    fun refreshQuietly() {
        if (job?.isActive == true) return
        read(quiet = true)
    }

    fun select(key: IssueKey?) = _state.update { it.copy(selected = key) }

    fun setOptions(change: (IssueGraphOptions) -> IssueGraphOptions) {
        val before = _state.value.options
        val after = change(before)
        if (after == before) return
        _state.update { it.copy(options = after) }
        if (after.openOnly != before.openOnly) refresh() else relayout()
    }

    private fun read(quiet: Boolean) {
        job?.cancel()
        if (!quiet) _state.update { it.copy(loading = true) }
        val openOnly = _state.value.options.openOnly
        job = scope.launch {
            try {
                val read = load(openOnly)
                val graph = withContext(Dispatchers.Default) { IssueGraph.build(read.issues) }
                _state.update { it.copy(graph = graph, truncated = read.truncated, error = null, unsupported = false) }
                relayout()
            } catch (e: CancellationException) {
                throw e
            } catch (e: GitHubApiException) {
                _state.update { it.copy(loading = false, error = e.error, unsupported = unsupported(e.error)) }
            }
        }
    }

    private fun relayout() {
        layoutJob?.cancel()
        layoutJob = scope.launch {
            val current = _state.value
            val graph = current.graph ?: return@launch
            val options = current.options
            val (layout, roots) = withContext(Dispatchers.Default) {
                IssueGraphView.layout(graph, options) to IssueGraphView.roots(graph, options)
            }
            _state.update {
                if (it.graph !== graph || it.options != options) it
                else it.copy(layout = layout, roots = roots, loading = false, selected = it.selected?.takeIf { key -> key in graph.nodes })
            }
        }
    }

    private fun unsupported(error: GitHubApiError) = error is GitHubApiError.GraphQL &&
        error.messages.any { m -> UNSUPPORTED_FIELDS.any { m.contains("'$it'") } }

    private companion object {
        val UNSUPPORTED_FIELDS = listOf("subIssues", "subIssuesSummary", "parent", "blockedBy", "blocking")
    }
}
