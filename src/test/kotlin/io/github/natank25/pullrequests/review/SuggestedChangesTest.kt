package io.github.natank25.pullrequests.review

import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestedChangesTest {
    private fun thread(
        line: Int? = 12, startLine: Int? = null, side: DiffSide = DiffSide.RIGHT, hunk: String? = HUNK,
        isOutdated: Boolean = false, path: String = "src/App.kt", originalLine: Int? = null,
    ) = ReviewThread(
        "T", path, line, startLine, side, isResolved = false, isOutdated = isOutdated, viewerCanResolve = true,
        viewerCanUnresolve = false, viewerCanReply = true, comments = emptyList(), originalLine = originalLine, diffHunk = hunk,
    )

    @Test
    fun `the commented lines are the end of the hunk on the thread's side`() {
        assertEquals(listOf("val c = 3"), SuggestedChanges.commentedLines(thread()))
        assertEquals(listOf("val a = 1", "val c = 3"), SuggestedChanges.commentedLines(thread(line = 12, startLine = 11)))
        assertEquals(listOf("val b = 2"), SuggestedChanges.commentedLines(thread(side = DiffSide.LEFT)))
        assertEquals(emptyList<String>(), SuggestedChanges.commentedLines(thread(hunk = null)))
    }

    @Test
    fun `a suggestion becomes a diff of the commented lines`() {
        val body = "Better:\n```suggestion\nval c = 4\n```\nThanks"
        assertEquals(
            "Better:\n**Suggested change**\n\n```diff\n- val c = 3\n+ val c = 4\n```\nThanks",
            SuggestedChanges.toMarkdown(body, thread(), "Suggested change"),
        )
    }

    @Test
    fun `other text and unclosed or other blocks are left alone`() {
        val plain = "```kotlin\nval x = 1\n```"
        assertEquals(plain, SuggestedChanges.toMarkdown(plain, thread(), "S"))
        val unclosed = "```suggestion\nval c = 4"
        assertEquals(unclosed, SuggestedChanges.toMarkdown(unclosed, thread(), "S"))
    }

    @Test
    fun `an empty suggestion deletes the lines, and backticks inside get a longer fence`() {
        assertEquals("**S**\n\n```diff\n- val c = 3\n```", SuggestedChanges.toMarkdown("```suggestion\n```", thread(), "S"))
        assertEquals(
            "**S**\n\n````diff\n- val c = 3\n+ s = ```\n````",
            SuggestedChanges.toMarkdown("````suggestion\ns = ```\n````", thread(), "S"),
        )
    }

    @Test
    fun `outdated threads are the unplaced ones, by file and original line`() {
        val threads = listOf(
            thread(path = "b.kt", line = null, isOutdated = true, originalLine = 3),
            thread(path = "a.kt"),
            thread(path = "a.kt", line = null, isOutdated = true, originalLine = 9),
            thread(path = "a.kt", line = 4, isOutdated = true, originalLine = 2),
        )
        assertEquals(
            listOf("a.kt" to 2, "a.kt" to 9, "b.kt" to 3),
            OutdatedThreadsPanel.outdated(threads).map { it.path to it.originalLine },
        )
    }

    @Test
    fun `an outdated thread shows the end of its hunk`() {
        assertEquals(" val a = 1\n-val b = 2\n+val c = 3", OutdatedThreadsPanel.lastLines(HUNK, 6))
        assertEquals("-val b = 2\n+val c = 3", OutdatedThreadsPanel.lastLines(HUNK + "\n", 2))
    }

    private companion object {
        const val HUNK = "@@ -10,2 +10,2 @@\n val a = 1\n-val b = 2\n+val c = 3"
    }
}
