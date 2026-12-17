package io.github.natank25.pullrequests.review

import com.intellij.diff.util.LineRange
import com.intellij.diff.util.Side
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.ReviewThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewDiffModelTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val threads = MutableStateFlow<List<ReviewThread>>(emptyList())
    private val drafts = MutableStateFlow<List<NewCommentDraft>>(emptyList())
    private val requested = mutableListOf<Triple<DiffSide, Int, Int?>>()
    private val showResolved = MutableStateFlow(false)

    /** An editor showing the head side only, line for line, like the right editor of a side-by-side diff. */
    private val model = ReviewDiffModel(
        scope, "src/App.kt", threads, drafts,
        // Head lines 4-5 are new: comments go on head lines 1 to 7.
        CommentableLines.of(listOf(CommentableLines.Change(4, 4, 4, 6))),
        locationToLine = { (side, line) -> line.takeIf { side == Side.RIGHT } },
        lineToLocation = { Side.RIGHT to it },
        onNewComment = { side, line, start -> requested += Triple(side, line, start) },
        onCancelComment = { _, _ -> },
        showResolved = showResolved,
    )

    private fun thread(id: String, line: Int, side: DiffSide = DiffSide.RIGHT, resolved: Boolean = false, path: String = "src/App.kt") =
        ReviewThread(id, path, line, null, side, resolved, false, true, true, true, emptyList())

    @After
    fun tearDown() = scope.cancel()

    private fun <T> await(what: () -> T, until: (T) -> Boolean): T = runBlocking {
        withTimeout(5_000) {
            while (!until(what())) kotlinx.coroutines.delay(5)
            what()
        }
    }

    private fun shown() = model.inlays.value.filterIsInstance<ReviewInlay.Thread>()
        .filter { it.isVisible.value && it.line.value != null }.map { it.thread.value.id to it.line.value }.toSet()

    @Test
    fun `threads go under their lines, resolved ones hidden, other sides and files left out`() {
        threads.value = listOf(
            thread("open", 3), thread("done", 6, resolved = true),
            thread("base", 2, DiffSide.LEFT), thread("other", 1, path = "src/Other.kt"),
        )
        val inlays = await({ model.inlays.value }) { it.size == 3 }
        assertEquals(setOf("open", "done", "base"), inlays.map { it.key }.toSet())
        assertEquals(setOf("open" to 2), shown())
        assertNull("not on this editor's side", inlays.single { it.key == "base" }.line.value)
        val controls = runBlocking { withTimeout(5_000) { model.gutterControlsState.first { it != null && it.linesWithComments.size == 2 } } }!!
        assertEquals(setOf(2, 5), controls.linesWithComments)
    }

    @Test
    fun `the gutter toggle shows a resolved thread and hides it again`() {
        threads.value = listOf(thread("open", 3), thread("done", 6, resolved = true))
        await({ model.inlays.value }) { it.size == 2 }
        model.toggleComments(5)
        assertEquals(setOf("open" to 2, "done" to 5), await({ shown() }) { it.size == 2 })
        model.toggleComments(5)
        await({ shown() }) { it.size == 1 }
        model.toggleComments(2)
        assertEquals(emptySet<Pair<String, Int?>>(), await({ shown() }) { it.isEmpty() })
    }

    @Test
    fun `showing resolved threads shows them all, and drops the gutter's toggles`() {
        threads.value = listOf(thread("open", 3), thread("done", 6, resolved = true))
        await({ model.inlays.value }) { it.size == 2 }
        model.toggleComments(2)
        await({ shown() }) { it.isEmpty() }
        showResolved.value = true
        assertEquals(setOf("open" to 2, "done" to 5), await({ shown() }) { it.size == 2 })
        model.toggleComments(5)
        assertEquals(setOf("open" to 2), await({ shown() }) { it.size == 1 })
        showResolved.value = false
        assertEquals(setOf("open" to 2), await({ shown() }) { it == setOf("open" to 2) })
    }

    @Test
    fun `a reloaded thread keeps its inlay`() {
        threads.value = listOf(thread("open", 3))
        val first = await({ model.inlays.value }) { it.size == 1 }.single()
        threads.value = listOf(thread("open", 3, resolved = true))
        await({ (first as ReviewInlay.Thread).thread.value.isResolved }) { it }
        assertTrue(model.inlays.value.single() === first)
    }

    @Test
    fun `new comments only on lines GitHub accepts, one line or a range of one side`() {
        val controls = runBlocking { withTimeout(5_000) { model.gutterControlsState.first { it != null } } }!!
        assertTrue(controls.isLineCommentable(1))
        assertTrue(controls.isLineCommentable(8))
        assertFalse(controls.isLineCommentable(0))
        assertFalse(controls.isLineCommentable(9))

        model.requestNewComment(3)
        model.requestNewComment(0)
        model.requestNewComment(LineRange(2, 4))
        assertFalse(model.canCreateComment(LineRange(0, 4)))
        assertEquals(listOf(Triple(DiffSide.RIGHT, 3, null), Triple(DiffSide.RIGHT, 4, 2)), requested)
    }

    @Test
    fun `comments being written show under their line`() {
        drafts.value = listOf(NewCommentDraft("src/App.kt", DiffSide.RIGHT, 4, null), NewCommentDraft("src/Other.kt", DiffSide.RIGHT, 1, null))
        val inlay = await({ model.inlays.value }) { it.isNotEmpty() }.single() as ReviewInlay.NewComment
        assertEquals(4, inlay.line.value)
        val controls = runBlocking { withTimeout(5_000) { model.gutterControlsState.first { it?.linesWithNewComments?.isNotEmpty() == true } } }!!
        assertEquals(setOf(4), controls.linesWithNewComments)
    }
}
