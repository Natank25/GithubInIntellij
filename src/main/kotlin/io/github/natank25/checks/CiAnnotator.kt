package io.github.natank25.checks

import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.diff.tools.util.text.LineOffsets
import com.intellij.diff.tools.util.text.LineOffsetsUtil
import com.intellij.ide.BrowserUtil
import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.text.StringUtil
import com.intellij.psi.PsiFile
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.AnnotationLevel
import io.github.natank25.api.model.CheckRun
import io.github.natank25.pullrequests.review.LocalEdits
import io.github.natank25.ui.plainForSwing

/**
 * What CI checks said about the file ([CiAnnotationsService]), on the lines it was about: lines moved by local edits
 * follow, annotations on lines changed since are dropped. Alt+Enter offers re-running the check's job, its log and
 * the check on GitHub.
 */
class CiAnnotator : ExternalAnnotator<CiAnnotator.Info, CiAnnotator.Result>(), DumbAware {
    class Info(val file: FileCiAnnotations, val documentText: CharSequence)

    /** [emptyLine]: [range] is empty, so the annotation goes after the line's end. */
    class Placed(val annotation: CiAnnotation, val range: TextRange, val emptyLine: Boolean)

    class Result(val repo: RepoCoordinates, val placed: List<Placed>)

    override fun collectInformation(file: PsiFile): Info? = collect(file)

    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): Info? = collect(file)

    private fun collect(file: PsiFile): Info? {
        val virtualFile = file.viewProvider.virtualFile
        val found = file.project.serviceIfCreated<CiAnnotationsService>()?.annotationsFor(virtualFile) ?: return null
        val document = file.viewProvider.document ?: return null
        return Info(found, document.immutableCharSequence)
    }

    override fun doAnnotate(info: Info): Result {
        val edits = info.file.commitText?.let { CiLines.edits(it, info.documentText) } ?: LocalEdits.NONE
        val offsets = LineOffsetsUtil.create(info.documentText)
        val placed = info.file.annotations.mapNotNull { place(it, edits, offsets, info.documentText) }
        return Result(info.file.repo, placed)
    }

    override fun apply(file: PsiFile, result: Result, holder: AnnotationHolder) {
        for (placed in result.placed) {
            val run = placed.annotation.run
            val annotation = placed.annotation.annotation
            val severity = when (annotation.level) {
                AnnotationLevel.FAILURE -> HighlightSeverity.ERROR
                AnnotationLevel.WARNING -> HighlightSeverity.WARNING
                AnnotationLevel.NOTICE -> HighlightSeverity.WEAK_WARNING
            }
            var builder = holder.newAnnotation(severity, description(placed.annotation))
                .range(placed.range)
                .tooltip(tooltip(placed.annotation))
            if (placed.emptyLine) builder = builder.afterEndOfLine()
            if (run.fromActions) {
                builder = builder.withFix(RerunJobFix(result.repo, run)).withFix(ShowLogFix(result.repo, run))
            }
            if (run.url.isNotEmpty()) builder = builder.withFix(OpenCheckFix(run))
            builder.create()
        }
    }

    private abstract class CiFix(private val text: String) : IntentionAction, DumbAware {
        override fun getText(): String = text
        override fun getFamilyName(): String = MyMessageBundle.message("ci.fix.family")
        override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean = true
        override fun startInWriteAction(): Boolean = false
        override fun generatePreview(project: Project, editor: Editor, psiFile: PsiFile): IntentionPreviewInfo = IntentionPreviewInfo.EMPTY
    }

    private class RerunJobFix(private val repo: RepoCoordinates, private val run: CheckRun) :
        CiFix(MyMessageBundle.message("ci.fix.rerun", plainForSwing(run.name))) {
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) = project.service<CiAnnotationsService>().rerun(repo, run)
    }

    private class ShowLogFix(private val repo: RepoCoordinates, private val run: CheckRun) :
        CiFix(MyMessageBundle.message("ci.fix.log", plainForSwing(run.name))) {
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) = project.service<CiAnnotationsService>().showLog(repo, run)
    }

    private class OpenCheckFix(private val run: CheckRun) : CiFix(MyMessageBundle.message("ci.fix.browser", plainForSwing(run.name))) {
        override fun invoke(project: Project, editor: Editor?, file: PsiFile?) = BrowserUtil.browse(run.url)
    }

    companion object {
        private const val TOOLTIP_LINES = 40

        /** Where [ci] goes in the document, or null when its lines changed since or are past the end. */
        internal fun place(ci: CiAnnotation, edits: LocalEdits, offsets: LineOffsets, text: CharSequence): Placed? {
            val annotation = ci.annotation
            val lines = CiLines.map(edits, annotation.startLine, annotation.endLine) ?: return null
            if (lines.last >= offsets.lineCount) return null
            val lineStart = offsets.getLineStart(lines.first)
            val startLineEnd = offsets.getLineEnd(lines.first)
            val end = offsets.getLineEnd(lines.last)
            val column = annotation.startColumn
            val start = if (column != null) (lineStart + column - 1).coerceIn(lineStart, startLineEnd)
            else (lineStart..<startLineEnd).firstOrNull { !text[it].isWhitespace() } ?: lineStart
            val endColumn = annotation.endColumn
            val rangeEnd = if (column != null && endColumn != null && lineStart + endColumn - 1 > start) {
                (lineStart + endColumn - 1).coerceAtMost(end)
            } else end
            return Placed(ci, TextRange(start, rangeEnd), emptyLine = rangeEnd == start)
        }

        /** "CI (test): Unresolved reference: fooo": the message's first line. */
        internal fun description(ci: CiAnnotation): String =
            MyMessageBundle.message("ci.annotation", ci.run.name, ci.annotation.message.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim())

        private fun tooltip(ci: CiAnnotation): String {
            val annotation = ci.annotation
            fun html(text: String) = text.lines().take(TOOLTIP_LINES).joinToString("<br/>") { StringUtil.escapeXmlEntities(it) }
            return buildString {
                append("<html><b>").append(StringUtil.escapeXmlEntities(MyMessageBundle.message("ci.tooltip.check", ci.run.name))).append("</b>")
                annotation.title?.let { append("<br/>").append(html(it)) }
                append("<br/>").append(html(annotation.message))
                annotation.rawDetails?.let { append("<br/><code>").append(html(it)).append("</code>") }
                append("</html>")
            }
        }
    }
}
