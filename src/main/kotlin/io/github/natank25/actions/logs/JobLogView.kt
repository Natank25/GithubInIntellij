package io.github.natank25.actions.logs

import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.LogicalPosition
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.editor.markup.HighlighterLayer
import com.intellij.openapi.editor.markup.HighlighterTargetArea
import com.intellij.openapi.editor.markup.TextAttributes
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.model.RunState
import java.awt.CardLayout
import java.awt.Font
import javax.swing.Icon
import javax.swing.JPanel

/**
 * A job's log in a read-only editor, one fold per step: the step's line shows its result in the gutter and its
 * duration; failed steps are open, the others folded, as are GitHub's `##[group]` blocks. Errors and warnings are
 * colored and marked on the scrollbar. The editor keeps its search, selection and copy. Call on the EDT.
 */
class JobLogView(project: Project, parent: Disposable) : BorderLayoutPanel() {
    private val document = EditorFactory.getInstance().createDocument("")
    private val editor = EditorFactory.getInstance().createViewer(document, project) as EditorEx
    private val message = JBPanelWithEmptyText()
    private val cards = CardLayout()
    private val content = JPanel(cards)

    /** The log shown, null with a message instead. */
    var shown: JobLogText? = null
        private set

    init {
        Disposer.register(parent) { EditorFactory.getInstance().releaseEditor(editor) }
        editor.settings.apply {
            isLineNumbersShown = true
            isFoldingOutlineShown = true
            isLineMarkerAreaShown = true
            isCaretRowShown = false
            isUseSoftWraps = false
            additionalLinesCount = 0
            additionalColumnsCount = 0
            isRightMarginShown = false
            isIndentGuidesShown = false
        }
        editor.setCaretEnabled(true)
        content.add(editor.component, EDITOR)
        content.add(message, MESSAGE)
        addToCenter(content)
        showMessage("")
    }

    fun showMessage(text: String) {
        shown = null
        message.emptyText.text = text
        cards.show(content, MESSAGE)
    }

    /** Shows [log], folded; the first failed step is scrolled to. */
    fun show(log: JobLogText) {
        shown = log
        ApplicationManager.getApplication().runWriteAction { document.setText(log.text) }
        val markup = editor.markupModel
        markup.removeAllHighlighters()
        val scheme = editor.colorsScheme
        val bold = TextAttributes(null, null, null, null, Font.BOLD)
        val grey = TextAttributes(NamedColorUtil.getInactiveTextColor(), null, null, null, Font.PLAIN)
        val error = scheme.getAttributes(ConsoleViewContentType.ERROR_OUTPUT_KEY)?.clone() ?: TextAttributes()
        if (error.foregroundColor == null) error.foregroundColor = JBColor.RED
        val warning = scheme.getAttributes(ConsoleViewContentType.LOG_WARNING_OUTPUT_KEY)?.clone() ?: TextAttributes()
        if (warning.foregroundColor == null) warning.foregroundColor = JBColor.ORANGE
        for (section in log.steps) {
            val start = document.getLineStartOffset(section.header)
            val end = document.getLineEndOffset(section.header)
            markup.addRangeHighlighter(start, start + section.nameLength, HighlighterLayer.ADDITIONAL_SYNTAX, bold, HighlighterTargetArea.EXACT_RANGE)
            if (end > start + section.nameLength) {
                markup.addRangeHighlighter(start + section.nameLength, end, HighlighterLayer.ADDITIONAL_SYNTAX, grey, HighlighterTargetArea.EXACT_RANGE)
            }
            markup.addLineHighlighter(section.header, HighlighterLayer.ADDITIONAL_SYNTAX, null).gutterIconRenderer = StateIcon(section.step.state)
        }
        for (header in log.groups.map { it.header }) {
            markup.addLineHighlighter(header, HighlighterLayer.ADDITIONAL_SYNTAX, bold)
        }
        // Marked on the scrollbar too.
        error.errorStripeColor = JBColor.RED
        warning.errorStripeColor = JBColor.ORANGE
        for ((lines, attributes) in listOf(log.errors to error, log.warnings to warning)) {
            for (line in lines) {
                markup.addLineHighlighter(line, HighlighterLayer.ERROR, attributes)
            }
        }
        val folding = editor.foldingModel
        folding.runBatchFoldingOperation {
            folding.allFoldRegions.forEach(folding::removeFoldRegion)
            for (section in log.steps.filter { it.hasLines }) {
                folding.addFoldRegion(document.getLineEndOffset(section.header), document.getLineEndOffset(section.last), PLACEHOLDER)
                    ?.isExpanded = section.step.state == RunState.FAILURE || !section.step.state.finished
            }
            for (group in log.groups.filter { it.last > it.header }) {
                folding.addFoldRegion(document.getLineEndOffset(group.header), document.getLineEndOffset(group.last), PLACEHOLDER)?.isExpanded = false
            }
        }
        cards.show(content, EDITOR)
        val failed = log.steps.firstOrNull { it.step.state == RunState.FAILURE }
        scrollTo(failed?.header ?: 0)
    }

    /** Opens step [number]'s fold and scrolls to it. */
    fun reveal(number: Int) {
        val section = shown?.steps?.firstOrNull { it.step.number == number } ?: return
        val folding = editor.foldingModel
        folding.runBatchFoldingOperation {
            folding.getCollapsedRegionAtOffset(document.getLineEndOffset(section.header))?.isExpanded = true
        }
        scrollTo(section.header)
    }

    /** The folds' state, for tests: (start line, expanded). */
    internal fun folds(): List<Pair<Int, Boolean>> = editor.foldingModel.allFoldRegions.map { document.getLineNumber(it.startOffset) to it.isExpanded }

    internal val text: String get() = document.text

    private fun scrollTo(line: Int) {
        if (line >= document.lineCount) return
        editor.caretModel.moveToLogicalPosition(LogicalPosition(line, 0))
        editor.scrollingModel.scrollTo(LogicalPosition(line, 0), ScrollType.CENTER_UP)
    }

    private class StateIcon(private val state: RunState) : GutterIconRenderer() {
        override fun getIcon(): Icon = ActionsPanel.stateIcon(state)
        override fun getTooltipText(): String = ActionsPanel.stateText(state)
        override fun equals(other: Any?) = other is StateIcon && other.state == state
        override fun hashCode() = state.hashCode()
    }

    companion object {
        private const val EDITOR = "editor"
        private const val MESSAGE = "message"
        private const val PLACEHOLDER = " … "
    }
}
