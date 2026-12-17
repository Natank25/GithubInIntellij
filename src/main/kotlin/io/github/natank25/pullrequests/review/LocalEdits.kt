package io.github.natank25.pullrequests.review

/**
 * Where the pull request head's lines are in a file being edited, from the ranges that differ between the head's
 * text and the document (both 0-based, ends exclusive, in order). Review mode uses it to keep threads on their
 * lines while the user edits, and to offer comments only on lines the user hasn't changed.
 */
class LocalEdits(private val ranges: List<Range>) {
    /** Lines [start1, end1) of the head became lines [start2, end2) of the document. */
    data class Range(val start1: Int, val end1: Int, val start2: Int, val end2: Int)

    /**
     * The document line of head line [line]. A line inside a changed range goes to the start of what replaced it
     * (or, if it was deleted, to the line after), so its thread stays near the code it was about.
     */
    fun headToDocument(line: Int): Int {
        var shift = 0
        for (r in ranges) {
            if (line < r.start1) break
            if (line < r.end1) return if (r.end2 > r.start2) r.start2 + minOf(line - r.start1, r.end2 - r.start2 - 1) else r.start2
            shift = r.end2 - r.end1
        }
        return line + shift
    }

    /** The document line of head line [line], or null if the user changed or deleted it. */
    fun unchangedHeadToDocument(line: Int): Int? {
        var shift = 0
        for (r in ranges) {
            if (line < r.start1) break
            if (line < r.end1) return null
            shift = r.end2 - r.end1
        }
        return line + shift
    }

    /** The head line of document line [line], or null if the user added or changed it. */
    fun documentToHead(line: Int): Int? {
        var shift = 0
        for (r in ranges) {
            if (line < r.start2) break
            if (line < r.end2) return null
            shift = r.end1 - r.end2
        }
        return line + shift
    }

    companion object {
        val NONE = LocalEdits(emptyList())
    }
}
