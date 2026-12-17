package io.github.natank25.pullrequests.review

import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.project.Project
import com.intellij.ui.EditorTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.ui.plainForSwing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * Conversations on lines that later commits changed, which the diff of the current head cannot place: each with
 * the diff lines it was made on and the same thread component as in the diff (reply, resolve, edit).
 */
internal class OutdatedThreadsPanel(private val project: Project, private val scope: CoroutineScope) : BorderLayoutPanel() {
    private val title = JBLabel().apply { font = JBFont.label().asBold(); border = JBUI.Borders.empty(6, 8) }
    private val list = JPanel(VerticalLayout(JBUI.scale(4))).apply { background = UIUtil.getListBackground() }

    /** Shown threads by ID, so a reload keeps a thread's component (and an open reply). */
    private val shown = mutableMapOf<String, Shown>()

    private class Shown(val flow: MutableStateFlow<ReviewThread>, val scope: CoroutineScope, val component: JComponent)

    init {
        addToTop(title)
        addToCenter(JBScrollPane(list).apply {
            horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
            border = JBUI.Borders.customLineTop(JBUI.CurrentTheme.CustomFrameDecorations.separatorForeground())
        })
    }

    /** Shows the outdated threads of the pull request [info] is about; [info]'s path is replaced by each thread's. */
    fun update(info: ReviewDiffInfo, threads: List<ReviewThread>) {
        val outdated = outdated(threads)
        title.text = MyMessageBundle.message("pr.files.outdated.title", outdated.size)
        val ids = outdated.map { it.id }.toSet()
        shown.keys.filter { it !in ids }.forEach { id -> shown.remove(id)?.scope?.cancel() }
        list.removeAll()
        var lastPath: String? = null
        for (thread in outdated) {
            if (thread.path != lastPath) {
                lastPath = thread.path
                list.add(JBLabel(plainForSwing(thread.path)).apply { border = JBUI.Borders.empty(8, 8, 0, 8); font = JBFont.label().asBold() })
            }
            val entry = shown[thread.id]?.also { it.flow.value = thread } ?: create(info.copy(path = thread.path), thread)
            list.add(entry.component)
        }
        list.revalidate()
        list.repaint()
    }

    private fun create(info: ReviewDiffInfo, thread: ReviewThread): Shown {
        val threadScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val flow = MutableStateFlow(thread)
        val inlay = ReviewInlay.Thread(flow, MutableStateFlow(null), MutableStateFlow(true))
        val component = JPanel(VerticalLayout(0)).apply {
            isOpaque = false
            thread.diffHunk?.let { add(hunk(it)) }
            add(ReviewInlayComponents(project, info).thread(threadScope, inlay))
        }
        return Shown(flow, threadScope, component).also { shown[thread.id] = it }
    }

    /** The end of the diff hunk the thread was made on, highlighted like a patch, read-only. */
    private fun hunk(diffHunk: String): JComponent {
        val text = lastLines(diffHunk, HUNK_LINES)
        val document = EditorFactory.getInstance().createDocument(text)
        val field = EditorTextField(document, project, FileTypeManager.getInstance().getStdFileType("Patch"), true, false).apply {
            setFontInheritedFromLAF(false)
            border = JBUI.Borders.empty()
        }
        return BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.empty(4, 42, 0, 8)
            addToCenter(field)
        }
    }

    companion object {
        /** How much of a hunk to show: the commented line and the lines just above it, as GitHub does. */
        const val HUNK_LINES = 6

        /** The threads the current diff cannot place, by file, then by original line. */
        fun outdated(threads: List<ReviewThread>): List<ReviewThread> = threads
            .filter { it.isOutdated || it.line == null }
            .sortedWith(compareBy({ it.path }, { it.originalLine ?: 0 }))

        /** The last [count] lines of [hunk], without its `@@` header. */
        fun lastLines(hunk: String, count: Int): String {
            val lines = hunk.trimEnd('\n').lines()
            val body = if (lines.firstOrNull()?.startsWith("@@") == true) lines.drop(1) else lines
            return body.takeLast(count).joinToString("\n")
        }
    }
}
