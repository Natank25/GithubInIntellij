package io.github.natank25.issues.detail

/** GitHub task lists in markdown: `- [ ]` and `- [x]` items. No Swing. */
object TaskLists {
    /** A list item starting with a task marker: `-`, `*`, `+` or `1.` / `1)`, then `[ ]`, `[x]` or `[X]`, then a space or the end. */
    private val TASK = Regex("""^( {0,3}(?:>\s?)*\s*(?:[-*+]|\d{1,9}[.)])\s+\[)([ xX])(](?=\s|$))""")
    private val FENCE = Regex("""^ {0,3}(`{3,}|~{3,})""")

    /**
     * [markdown] with its [index]-th task (0 = first, in the document's order, code blocks skipped) ticked when it
     * wasn't and unticked when it was; null when there is no such task.
     */
    fun toggle(markdown: String, index: Int): String? {
        val lines = markdown.split("\n").toMutableList()
        var fence: String? = null
        var count = 0
        for ((i, line) in lines.withIndex()) {
            val text = line.removeSuffix("\r")
            val fenceMatch = FENCE.find(text)
            if (fence != null) {
                if (fenceMatch != null && fenceMatch.groupValues[1].first() == fence.first() && fenceMatch.groupValues[1].length >= fence.length) fence = null
                continue
            }
            if (fenceMatch != null) {
                fence = fenceMatch.groupValues[1]
                continue
            }
            val task = TASK.find(text) ?: continue
            if (count++ != index) continue
            val mark = if (task.groupValues[2] == " ") "x" else " "
            lines[i] = task.groupValues[1] + mark + task.groupValues[3] + line.substring(task.range.last + 1)
            return lines.joinToString("\n")
        }
        return null
    }

}
