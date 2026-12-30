package io.github.natank25.notifications

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.treeStructure.Tree
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import java.awt.Container
import java.time.Instant
import javax.swing.tree.DefaultMutableTreeNode

class NotificationTreeTest : BasePlatformTestCase() {
    private val t = Instant.parse("2026-12-30T20:00:00Z")
    private val pr = GitHubNotification("1", true, "review_requested", t, "Add OAuth flow", NotificationSubject.PULL_REQUEST, "octo/hello", 199,
        "https://github.com/octo/hello/pull/199", lastReadAt = t.minusSeconds(600))
    private val mention = ThreadEvent(ThreadEventKind.MENTIONED, t, "alice", reference = 205, referenceRepository = "octo/hello")

    fun testTheRowSaysWhatHappenedAndTheTooltipWhyItCame() {
        val state = NotificationsState(threads = listOf(pr), subjects = mapOf("1" to SubjectInfo(SubjectState.OPEN, listOf(mention))), viewer = "me")
        val renderer = NotificationsPanel.NotificationTreeRenderer({ state })
        val component = renderer.getTreeCellRendererComponent(Tree(), DefaultMutableTreeNode(pr), false, false, false, 0, false) as SimpleColoredComponent
        val text = component.getCharSequence(false).toString()
        assertTrue(text, text.contains("octo/hello #199 · Mentioned in #205 · "))
        assertFalse(text, text.contains("review requested"))
        assertEquals("Open pull request · Review requested · Unread", component.toolTipText)
    }

    fun testAnEventWithAnExcerptTakesTwoLines() {
        val comment = ThreadEvent(ThreadEventKind.COMMENTED, t, "carol", excerpt = "It also happens on macOS")
        val node = DefaultMutableTreeNode(NotificationsPanel.Child(pr, NotificationsPanel.Line.Row(ThreadRow.Event(comment, true))))
        val renderer = NotificationsPanel.NotificationTreeRenderer({ NotificationsState() })
        val component = renderer.getTreeCellRendererComponent(Tree(), node, false, false, true, 1, false) as Container
        val lines = component.components.map { (it as SimpleColoredComponent).getCharSequence(false).toString() }
        assertTrue(lines[0], lines[0].startsWith("carol commented"))
        assertEquals("“It also happens on macOS”", lines[1])
    }

    fun testAnExpandedNotificationsLines() {
        assertEquals("collapsed or loading", listOf(NotificationsPanel.Line.Loading), NotificationsPanel.lines(null))
        assertEquals(listOf(NotificationsPanel.Line.Failed(GitHubApiError.Unauthorized)),
            NotificationsPanel.lines(ThreadDetails(null, loading = false, error = GitHubApiError.Unauthorized)))
        assertEquals(listOf(NotificationsPanel.Line.NoRun), NotificationsPanel.lines(ThreadDetails(null, loading = false, ciMissing = true)))
        val lines = NotificationsPanel.lines(ThreadDetails(t.minusSeconds(60), loading = false, info = SubjectInfo(null, listOf(mention))))
        assertEquals(listOf(NotificationsPanel.Line.Row(ThreadRow.Event(mention, true)), NotificationsPanel.Line.Row(ThreadRow.Divider(t.minusSeconds(60)))), lines)
    }
}
