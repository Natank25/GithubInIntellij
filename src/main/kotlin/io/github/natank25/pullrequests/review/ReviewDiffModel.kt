package io.github.natank25.pullrequests.review

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import com.intellij.collaboration.ui.codereview.editor.CodeReviewCommentableEditorModel
import com.intellij.collaboration.ui.codereview.editor.CodeReviewEditorGutterControlsModel
import com.intellij.collaboration.ui.codereview.editor.CodeReviewEditorModel
import com.intellij.collaboration.ui.codereview.editor.CodeReviewInlayModel
import com.intellij.diff.comparison.ComparisonManager
import com.intellij.diff.comparison.ComparisonPolicy
import com.intellij.diff.util.LineRange
import com.intellij.diff.util.Side
import com.intellij.openapi.progress.DumbProgressIndicator
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** A line of one side of a diff, 0-based, as `collaborationTools` passes it. */
typealias DiffLocation = Pair<Side, Int>

fun DiffSide.toSide(): Side = if (this == DiffSide.LEFT) Side.LEFT else Side.RIGHT
fun Side.toDiffSide(): DiffSide = if (this == Side.LEFT) DiffSide.LEFT else DiffSide.RIGHT

/**
 * The lines GitHub accepts comments on: those in the diff's hunks, which are the changed lines with
 * [CONTEXT] unchanged lines around them (git's default, which GitHub uses), on either side.
 */
class CommentableLines(private val left: List<IntRange>, private val right: List<IntRange>) {
    fun contains(side: Side, line: Int): Boolean = (if (side == Side.LEFT) left else right).any { line in it }

    /** A changed range: lines [start1, end1) of the left side became [start2, end2) of the right side. */
    data class Change(val start1: Int, val end1: Int, val start2: Int, val end2: Int)

    companion object {
        const val CONTEXT = 3

        fun of(changes: List<Change>): CommentableLines = CommentableLines(
            changes.map { (it.start1 - CONTEXT).coerceAtLeast(0) until it.end1 + CONTEXT },
            changes.map { (it.start2 - CONTEXT).coerceAtLeast(0) until it.end2 + CONTEXT },
        )

        /** Compares the two sides' text line by line, as git does. */
        fun compare(left: CharSequence, right: CharSequence): CommentableLines = of(
            ComparisonManager.getInstance().compareLines(left, right, ComparisonPolicy.DEFAULT, DumbProgressIndicator.INSTANCE)
                .map { Change(it.startLine1, it.endLine1, it.startLine2, it.endLine2) },
        )
    }
}

/** An inlay under a line of the diff: a review thread or a comment being written. */
sealed class ReviewInlay : CodeReviewInlayModel {
    /** A thread; [thread] follows reloads so the inlay keeps its component (and an open reply). */
    class Thread(val thread: MutableStateFlow<ReviewThread>, override val line: StateFlow<Int?>, override val isVisible: StateFlow<Boolean>) : ReviewInlay() {
        override val key: Any = thread.value.id
    }

    class NewComment(val draft: NewCommentDraft, override val line: StateFlow<Int?>) : ReviewInlay() {
        override val key: Any = draft.id
        override val isVisible: StateFlow<Boolean> = MutableStateFlow(true)
    }
}

/**
 * One diff editor's review: where threads and new comments go, which lines take a comment ("+" in the gutter),
 * and the gutter's show/hide toggle. Resolved threads start hidden, like the bundled GitHub plugin's, unless
 * [showResolved]; changing it drops the per-thread toggles.
 *
 * [locationToLine] and [lineToLocation] map between this editor's lines and the diff's sides.
 */
class ReviewDiffModel(
    scope: CoroutineScope,
    private val path: String,
    threads: StateFlow<List<ReviewThread>>,
    drafts: StateFlow<List<NewCommentDraft>>,
    private val commentable: CommentableLines?,
    private val locationToLine: (DiffLocation) -> Int?,
    private val lineToLocation: (Int) -> DiffLocation?,
    /** Opens a comment under a line (0-based) of a side, from a start line for several. */
    private val onNewComment: (side: DiffSide, line: Int, startLine: Int?) -> Unit,
    /** Closes the comment being written at that place, if it is still empty. */
    private val onCancelComment: (side: DiffSide, line: Int) -> Unit,
    /** Changes whenever [locationToLine] / [lineToLocation] map differently, e.g. after an edit in review mode. */
    private val mappingChanges: StateFlow<Int> = MutableStateFlow(0),
    private val showResolved: StateFlow<Boolean> = MutableStateFlow(false),
) : CodeReviewEditorModel<ReviewInlay>, CodeReviewCommentableEditorModel.WithMultilineComments {

    /** Threads whose visibility the user switched from the default (resolved hidden unless [showResolved], others shown). */
    private val toggled = MutableStateFlow<Set<String>>(emptySet())

    init {
        scope.launch { showResolved.drop(1).collect { toggled.value = emptySet() } }
    }

    private fun shownByDefault(thread: ReviewThread, showResolved: Boolean) = !thread.isResolved || showResolved
    private val threadInlays = mutableMapOf<String, ReviewInlay.Thread>()
    private val draftInlays = mutableMapOf<String, ReviewInlay.NewComment>()

    private fun line(side: DiffSide, line: Int?): Int? = line?.let { locationToLine(side.toSide() to it) }

    private val fileThreads = threads.map { all -> ThreadPlacement.place(all, path).map { it.thread } }

    private val threadList: StateFlow<List<ReviewInlay.Thread>> = fileThreads.map { list ->
        val ids = list.map { it.id }.toSet()
        threadInlays.keys.retainAll(ids)
        list.map { thread ->
            threadInlays[thread.id]?.also { it.thread.value = thread } ?: run {
                val flow = MutableStateFlow(thread)
                val line = combine(flow, mappingChanges) { t, _ -> line(t.side, t.line?.minus(1)) }
                    .stateIn(scope, SharingStarted.Eagerly, line(thread.side, thread.line?.minus(1)))
                val visible = combine(flow, toggled, showResolved) { t, switched, all -> shownByDefault(t, all) != (t.id in switched) }
                    .stateIn(scope, SharingStarted.Eagerly, shownByDefault(thread, showResolved.value))
                ReviewInlay.Thread(flow, line, visible).also { threadInlays[thread.id] = it }
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val draftList: StateFlow<List<ReviewInlay.NewComment>> = drafts.map { list ->
        val mine = list.filter { it.path == path }
        draftInlays.keys.retainAll(mine.map { it.id }.toSet())
        mine.map { draft ->
            draftInlays.getOrPut(draft.id) {
                ReviewInlay.NewComment(draft, mappingChanges.map { line(draft.side, draft.line) }
                    .stateIn(scope, SharingStarted.Eagerly, line(draft.side, draft.line)))
            }
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val inlays: StateFlow<Collection<ReviewInlay>> =
        combine(threadList, draftList) { t, d -> t + d }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val gutterControlsState: StateFlow<CodeReviewEditorGutterControlsModel.ControlsState?> =
        combine(threadList, draftList, mappingChanges) { t, d, _ ->
            // Mapped here rather than read from the inlays' line flows, which may not have caught up with a remap yet.
            Controls(
                t.mapNotNullTo(mutableSetOf()) { inlay -> inlay.thread.value.let { line(it.side, it.line?.minus(1)) } },
                d.mapNotNullTo(mutableSetOf()) { line(it.draft.side, it.draft.line) },
            )
        }.stateIn(scope, SharingStarted.Eagerly, null)

    private inner class Controls(
        override val linesWithComments: Set<Int>,
        override val linesWithNewComments: Set<Int>,
    ) : CodeReviewEditorGutterControlsModel.ControlsState {
        override fun isLineCommentable(lineIdx: Int): Boolean = isCommentable(lineIdx)
    }

    private fun isCommentable(lineIdx: Int): Boolean {
        val lines = commentable ?: return false
        val (side, line) = lineToLocation(lineIdx) ?: return false
        return lines.contains(side, line)
    }

    override fun canCreateComment(lineRange: LineRange): Boolean {
        val start = lineToLocation(lineRange.start) ?: return false
        val end = lineToLocation(lineRange.end) ?: return false
        return start.first == end.first && isCommentable(lineRange.start) && isCommentable(lineRange.end)
    }

    override fun requestNewComment(lineRange: LineRange) {
        if (!canCreateComment(lineRange)) return
        val (side, start) = lineToLocation(lineRange.start) ?: return
        val end = lineToLocation(lineRange.end)?.second ?: return
        onNewComment(side.toDiffSide(), end, start.takeIf { it < end })
    }

    override fun requestNewComment(lineIdx: Int) {
        if (!isCommentable(lineIdx)) return
        val (side, line) = lineToLocation(lineIdx) ?: return
        onNewComment(side.toDiffSide(), line, null)
    }

    override fun cancelNewComment(lineIdx: Int) {
        val (side, line) = lineToLocation(lineIdx) ?: return
        onCancelComment(side.toDiffSide(), line)
    }

    /** The gutter's comment icon: shows the line's threads if any is hidden, else hides them all. */
    override fun toggleComments(lineIdx: Int) {
        val onLine = threadList.value.filter { it.line.value == lineIdx }
        if (onLine.isEmpty()) return
        val show = onLine.any { !it.isVisible.value }
        toggled.update { switched ->
            onLine.fold(switched) { acc, inlay ->
                val thread = inlay.thread.value
                // Visible when shown by default xor switched; pick the switch that gives the wanted visibility.
                if (show == shownByDefault(thread, showResolved.value)) acc - thread.id else acc + thread.id
            }
        }
    }
}
