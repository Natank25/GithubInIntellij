package io.github.natank25.pullrequests.review

import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread

/**
 * GitHub's suggested changes: a ```` ```suggestion ```` block in a review comment holds the text that should
 * replace the commented lines. Shown as a diff, the commented lines (taken from the thread's diff hunk) removed and
 * the suggestion added, under a "Suggested change" heading, in Markdown that still goes through the sanitizer.
 */
internal object SuggestedChanges {
    private val OPEN = Regex("""^ {0,3}(`{3,})\s*suggestion\s*$""")

    /** [body] with each suggestion block rewritten as a diff block headed by [heading]. Other text is unchanged. */
    fun toMarkdown(body: String, thread: ReviewThread, heading: String): String {
        val lines = body.lines()
        if (lines.none { OPEN.matches(it) }) return body
        val commented = commentedLines(thread)
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val fence = OPEN.matchEntire(lines[i])?.groupValues?.get(1)
            val end = fence?.let { f -> (i + 1 until lines.size).firstOrNull { lines[it].trim().let { t -> t.startsWith(f) && t.all { c -> c == '`' } } } }
            if (fence == null || end == null) {
                out += lines[i++]
                continue
            }
            val suggested = lines.subList(i + 1, end)
            val longest = (commented + suggested).maxOfOrNull { longestBacktickRun(it) } ?: 0
            val diffFence = "`".repeat(maxOf(3, longest + 1))
            out += "**$heading**"
            out += ""
            out += "${diffFence}diff"
            commented.forEach { out += "- $it" }
            suggested.forEach { out += "+ $it" }
            out += diffFence
            i = end + 1
        }
        return out.joinToString("\n")
    }

    /**
     * The lines the thread was made on, from the end of its diff hunk: the lines of its side (a removed line is
     * not on the head side, an added one not on the base side), as many as the comment covers. Empty without a hunk.
     */
    fun commentedLines(thread: ReviewThread): List<String> {
        val hunk = thread.diffHunk ?: return emptyList()
        val end = thread.originalLine ?: thread.line ?: return emptyList()
        val start = thread.originalStartLine ?: thread.startLine ?: end
        val count = (end - start + 1).coerceAtLeast(1)
        val skipped = if (thread.side == DiffSide.RIGHT) '-' else '+'
        return hunk.trimEnd('\n').lines()
            .filter { !it.startsWith("@@") && !it.startsWith(skipped) && !it.startsWith("\\") }
            .takeLast(count)
            .map { it.drop(1) }
    }

    /** The lines of [body]'s suggestion when it has exactly one (GitHub applies one at a time), else null. */
    fun suggestion(body: String): List<String>? {
        val lines = body.lines()
        val blocks = mutableListOf<List<String>>()
        var i = 0
        while (i < lines.size) {
            val fence = OPEN.matchEntire(lines[i])?.groupValues?.get(1)
            val end = fence?.let { f -> (i + 1 until lines.size).firstOrNull { lines[it].trim().let { t -> t.startsWith(f) && t.all { c -> c == '`' } } } }
            if (fence == null || end == null) {
                i++
                continue
            }
            blocks += lines.subList(i + 1, end).map { it.removeSuffix("\r") }
            i = end + 1
        }
        return blocks.singleOrNull()
    }

    /**
     * Where the commented lines are now in a file's [lines] (0-based): at [expected] (the thread's lines) when they
     * still read [commented], else the one place that does, nearest to [expected] when several do. Without
     * [commented] (no hunk), [expected] itself. Null when they are nowhere, so nothing wrong gets replaced.
     */
    fun locate(lines: List<String>, expected: IntRange, commented: List<String>): IntRange? {
        if (commented.isEmpty()) return expected.takeIf { it.first >= 0 && it.last < lines.size }
        fun matchesAt(start: Int) = start >= 0 && start + commented.size <= lines.size &&
            commented.indices.all { lines[start + it].trimEnd() == commented[it].trimEnd() }
        if (matchesAt(expected.first)) return expected.first until expected.first + commented.size
        val found = (0..lines.size - commented.size).filter(::matchesAt)
        val start = found.minByOrNull { kotlin.math.abs(it - expected.first) } ?: return null
        return start until start + commented.size
    }

    private fun longestBacktickRun(line: String): Int =
        Regex("`+").findAll(line).maxOfOrNull { it.value.length } ?: 0
}
