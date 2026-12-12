package io.github.natank25.pullrequests.review

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffContext
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.tools.simple.SimpleDiffTool
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.diff.tools.util.side.TwosideTextDiffViewer
import com.intellij.diff.util.Side
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.DiffSide
import io.github.natank25.api.model.IssueComment
import io.github.natank25.api.model.ReviewThread
import java.time.Instant

class ReviewDiffExtensionTest : BasePlatformTestCase() {
    // A fake host, so nothing reaches a real token or the network.
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    private fun thread(id: String, path: String, line: Int, side: DiffSide, resolved: Boolean = false) = ReviewThread(
        id, path, line, null, side, resolved, false, true, true, true,
        listOf(IssueComment("C_$id", "https://example.invalid/c", null, "Comment $id", Instant.EPOCH, null, false, false)),
    )

    fun testThreadsAppearUnderTheirLinesOnTheirSide() {
        project.service<ReviewThreads>().put(repo, 7, listOf(
            thread("right", "src/App.kt", 2, DiffSide.RIGHT),
            thread("left", "src/App.kt", 1, DiffSide.LEFT, resolved = true),
            thread("elsewhere", "src/Other.kt", 1, DiffSide.RIGHT),
        ))
        val factory = DiffContentFactory.getInstance()
        val request = SimpleDiffRequest("App.kt", factory.create(project, "a\nb\nc\n"), factory.create(project, "a\nB\nc\nd\n"), null, null)
        request.putUserData(ReviewDiffInfo.KEY, ReviewDiffInfo(repo, 7, "src/App.kt", "PR_7", "head"))
        val context = object : DiffContext() {
            private val data = UserDataHolderBase()
            override fun getProject() = this@ReviewDiffExtensionTest.project
            override fun isWindowFocused() = true
            override fun isFocusedInWindow() = false
            override fun requestFocusInWindow() = Unit
            override fun <T : Any?> getUserData(key: com.intellij.openapi.util.Key<T>): T? = data.getUserData(key)
            override fun <T : Any?> putUserData(key: com.intellij.openapi.util.Key<T>, value: T?) = data.putUserData(key, value)
        }
        val viewer = SimpleDiffTool.INSTANCE.createComponent(context, request) as DiffViewerBase
        try {
            viewer.init()
            ReviewDiffExtension().onViewerCreated(viewer, context, request)
            val twoside = viewer as TwosideTextDiffViewer
            fun threadsOn(side: Side): List<Int> {
                val editor = twoside.getEditor(side)
                return editor.inlayModel.getBlockElementsInRange(0, editor.document.textLength)
                    .map { editor.document.getLineNumber(it.offset) }
            }
            val deadline = System.currentTimeMillis() + 10_000
            while (threadsOn(Side.RIGHT).isEmpty() && System.currentTimeMillis() < deadline) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(10)
            }
            assertEquals("under head line 2 (0-based 1)", listOf(1), threadsOn(Side.RIGHT))
            assertEquals("a resolved thread starts hidden, like the bundled plugin's", emptyList<Int>(), threadsOn(Side.LEFT))

            project.service<ReviewThreads>().put(repo, 7, emptyList())
            val removed = System.currentTimeMillis() + 10_000
            while (threadsOn(Side.RIGHT).isNotEmpty() && System.currentTimeMillis() < removed) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(10)
            }
            assertEquals("a thread that is gone is removed", emptyList<Int>(), threadsOn(Side.RIGHT))
        } finally {
            Disposer.dispose(viewer)
        }
    }
}
