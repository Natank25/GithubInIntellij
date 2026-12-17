package io.github.natank25.pullrequests.review

import com.intellij.diff.util.Side
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalEditsTest {
    @Test
    fun `no edits map every line to itself`() {
        assertEquals(5, LocalEdits.NONE.headToDocument(5))
        assertEquals(5, LocalEdits.NONE.documentToHead(5))
    }

    @Test
    fun `lines added above move head lines down`() {
        // Two lines inserted before head line 3.
        val edits = LocalEdits(listOf(LocalEdits.Range(3, 3, 3, 5)))
        assertEquals(2, edits.headToDocument(2))
        assertEquals(5, edits.headToDocument(3))
        assertEquals(10, edits.headToDocument(8))
        assertNull("an added line is not the head's", edits.documentToHead(3))
        assertNull(edits.documentToHead(4))
        assertEquals(3, edits.documentToHead(5))
    }

    @Test
    fun `deleted lines move head lines up and keep their threads at the cut`() {
        // Head lines 2-4 deleted.
        val edits = LocalEdits(listOf(LocalEdits.Range(2, 5, 2, 2)))
        assertEquals(2, edits.headToDocument(3))
        assertEquals(3, edits.headToDocument(6))
        assertEquals(6, edits.documentToHead(3))
        assertEquals(1, edits.documentToHead(1))
    }

    @Test
    fun `changed lines map into their replacement, and take no comments`() {
        // Head lines 4-5 replaced by document lines 4-6; then a line deleted at head 10.
        val edits = LocalEdits(listOf(LocalEdits.Range(4, 6, 4, 7), LocalEdits.Range(10, 11, 11, 11)))
        assertEquals(4, edits.headToDocument(4))
        assertEquals(5, edits.headToDocument(5))
        assertEquals(8, edits.headToDocument(7))
        assertNull(edits.documentToHead(6))
        assertEquals(7, edits.documentToHead(8))
        assertEquals(11, edits.headToDocument(11))
        assertEquals(11, edits.documentToHead(11))
    }

    @Test
    fun `a thread follows its line when the document changes`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val edits = MutableStateFlow(LocalEdits.NONE)
            val changes = MutableStateFlow(0)
            val model = ReviewDiffModel(
                scope, "a.kt",
                MutableStateFlow(listOf(ReviewThread("t", "a.kt", 3, null, DiffSide.RIGHT, false, false, true, true, true, emptyList()))),
                MutableStateFlow(emptyList()),
                CommentableLines.of(listOf(CommentableLines.Change(0, 0, 0, 10))),
                locationToLine = { (side, line) -> if (side == Side.RIGHT) edits.value.headToDocument(line) else null },
                lineToLocation = { line -> edits.value.documentToHead(line)?.let { Side.RIGHT to it } },
                onNewComment = { _, _, _ -> },
                onCancelComment = { _, _ -> },
                mappingChanges = changes,
            )
            fun line() = runBlocking {
                withTimeout(5_000) {
                    while (model.inlays.value.isEmpty()) delay(5)
                    (model.inlays.value.single() as ReviewInlay.Thread).line
                }
            }
            assertEquals(2, line().value)
            edits.value = LocalEdits(listOf(LocalEdits.Range(0, 0, 0, 2)))
            changes.update { it + 1 }
            runBlocking { withTimeout(5_000) { while (line().value != 4) delay(5) } }
            val controls = runBlocking { withTimeout(5_000) { while (model.gutterControlsState.value?.linesWithComments != setOf(4)) delay(5); model.gutterControlsState.value!! } }
            assertEquals(false, controls.isLineCommentable(1))
            assertEquals(true, controls.isLineCommentable(4))
        } finally {
            scope.cancel()
        }
    }
}
