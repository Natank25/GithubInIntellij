package io.github.natank25.checks

import com.intellij.diff.comparison.ComparisonManager
import com.intellij.diff.comparison.ComparisonPolicy
import com.intellij.openapi.progress.DumbProgressIndicator
import io.github.natank25.pullrequests.review.LocalEdits

/** Where an annotated commit's lines are in the document being edited. */
object CiLines {
    /** The ranges that differ between [commitText] and [documentText]. */
    fun edits(commitText: String, documentText: CharSequence): LocalEdits {
        if (documentText.contentEquals(commitText)) return LocalEdits.NONE
        val fragments = ComparisonManager.getInstance().compareLines(commitText, documentText, ComparisonPolicy.DEFAULT, DumbProgressIndicator.INSTANCE)
        return LocalEdits(fragments.map { LocalEdits.Range(it.startLine1, it.endLine1, it.startLine2, it.endLine2) })
    }

    /**
     * The document's 0-based lines of an annotation on 1-based lines [startLine]..[endLine] of the commit, or null
     * when any of them was changed since: the code it was about is gone.
     */
    fun map(edits: LocalEdits, startLine: Int, endLine: Int): IntRange? {
        val lines = (startLine - 1..<endLine).map { edits.unchangedHeadToDocument(it) ?: return null }
        return lines.first()..lines.last()
    }
}
