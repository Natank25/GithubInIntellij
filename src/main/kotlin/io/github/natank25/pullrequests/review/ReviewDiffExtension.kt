package io.github.natank25.pullrequests.review

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.fragmented.UnifiedDiffViewer
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.tools.util.base.DiffViewerListener
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.Side
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Inlay
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.impl.EditorEmbeddedComponentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.ui.JBUI
import io.github.natank25.PluginScope
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Shows a pull request's review threads under their lines in diffs opened from the Files Changed tab. */
class ReviewDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val info = request.getUserData(ReviewDiffInfo.KEY) ?: return
        val project = context.project ?: return
        if (viewer !is DiffViewerBase || viewer !is TwosideTextDiffViewer && viewer !is UnifiedDiffViewer) return
        ThreadsInDiff(project, viewer, info).install()
    }
}

/** Keeps one diff viewer's thread components in step with [ReviewThreads]. */
private class ThreadsInDiff(private val project: Project, private val viewer: DiffViewerBase, private val info: ReviewDiffInfo) {
    private val scope = project.service<PluginScope>().childScope()
    private var threads: List<ReviewThread> = emptyList()

    /** Shown threads by ID, with where they are, so an unchanged thread keeps its component (and open reply box). */
    private val shown = mutableMapOf<String, Shown>()

    private class Shown(val view: ReviewThreadView, val editor: EditorEx, val line: Int, val inlay: Inlay<*>)

    fun install() {
        Disposer.register(viewer) {
            scope.cancel()
            clear()
        }
        // Thread components follow the editor's width.
        val editors = when (viewer) {
            is TwosideTextDiffViewer -> viewer.editors
            is UnifiedDiffViewer -> listOf(viewer.editor)
            else -> emptyList()
        }
        editors.forEach { editor ->
            var lastWidth = editor.scrollingModel.visibleArea.width
            editor.scrollingModel.addVisibleAreaListener({ event ->
                if (event.newRectangle.width != lastWidth) {
                    lastWidth = event.newRectangle.width
                    shown.values.filter { it.editor === editor }.forEach { it.view.revalidate(); it.inlay.update() }
                }
            }, viewer)
        }
        viewer.addListener(object : DiffViewerListener() {
            // The unified viewer rebuilds its document on every rediff, losing the inlays; the two-sided one keeps
            // them, and placing again is then a no-op.
            override fun onAfterRediff() = place(force = viewer is UnifiedDiffViewer)
        })
        scope.launch(Dispatchers.EDT) {
            project.service<ReviewThreads>().state(info.repo, info.number).collect {
                threads = it.threads
                place(force = false)
            }
        }
    }

    private fun place(force: Boolean) {
        if (force) clear()
        val wanted = ThreadPlacement.place(threads, info.path).mapNotNull { placed ->
            val (editor, line) = locate(placed) ?: return@mapNotNull null
            Triple(placed.thread, editor, line)
        }
        val wantedIds = wanted.map { it.first.id }.toSet()
        shown.keys.filter { it !in wantedIds }.forEach { remove(it) }
        for ((thread, editor, line) in wanted) {
            val current = shown[thread.id]
            if (current != null && current.view.thread == thread && current.editor === editor && current.line == line && current.inlay.isValid) continue
            remove(thread.id)
            add(thread, editor, line)
        }
    }

    /** The editor and its line showing [placed], or null when the viewer does not show that side or line. */
    private fun locate(placed: ThreadPlacement.Placed): Pair<EditorEx, Int>? {
        val side = if (placed.side == DiffSide.LEFT) Side.LEFT else Side.RIGHT
        val (editor, line) = when (viewer) {
            is TwosideTextDiffViewer -> viewer.getEditor(side) to placed.line
            is UnifiedDiffViewer -> viewer.editor to viewer.transferLineToOneside(side, placed.line)
            else -> return null
        }
        if (line < 0 || line >= editor.document.lineCount) return null
        return editor to line
    }

    private fun add(thread: ReviewThread, editor: EditorEx, line: Int) {
        val view = ReviewThreadView(project, scope, viewer, info, thread) {
            editor.scrollingModel.visibleArea.width - editor.gutterComponentEx.width - JBUI.scale(40)
        }
        val offset = editor.document.getLineEndOffset(line)
        val properties = EditorEmbeddedComponentManager.Properties(
            EditorEmbeddedComponentManager.ResizePolicy.none(), null, true, false, 0, offset,
        )
        val inlay = EditorEmbeddedComponentManager.getInstance().addComponent(editor, view, properties) ?: return
        shown[thread.id] = Shown(view, editor, line, inlay)
    }

    private fun remove(id: String) {
        shown.remove(id)?.let { Disposer.dispose(it.inlay) }
    }

    private fun clear() {
        shown.keys.toList().forEach(::remove)
    }
}
