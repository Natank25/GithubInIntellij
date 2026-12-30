package io.github.natank25.notifications

import com.intellij.icons.AllIcons
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBList
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.SubjectState
import io.github.natank25.ui.GHInPlaceIcons
import java.awt.Color
import java.awt.Component
import java.awt.Graphics
import java.awt.image.BufferedImage
import java.time.Instant
import javax.swing.Icon

class NotificationIconsTest : BasePlatformTestCase() {
    private fun notification(subject: NotificationSubject, reason: String = "subscribed", runState: RunState? = null, title: String = "Title") =
        GitHubNotification("1", true, reason, Instant.EPOCH, title, subject, "octo/hello", 3, "https://github.com/octo/hello", runState)

    fun testTheBaseShowsTheSubjectInItsStateNow() {
        val issue = notification(NotificationSubject.ISSUE)
        assertSame(GHInPlaceIcons.IssueOpen, NotificationIcons.base(issue, null))
        assertSame(GHInPlaceIcons.IssueOpen, NotificationIcons.base(issue, SubjectState.OPEN))
        assertSame(GHInPlaceIcons.IssueClosed, NotificationIcons.base(issue, SubjectState.CLOSED))
        assertSame(GHInPlaceIcons.IssueNotPlanned, NotificationIcons.base(issue, SubjectState.NOT_PLANNED))
        val pr = notification(NotificationSubject.PULL_REQUEST)
        assertSame(GHInPlaceIcons.PullRequestOpen, NotificationIcons.base(pr, null))
        assertSame(GHInPlaceIcons.PullRequestDraft, NotificationIcons.base(pr, SubjectState.DRAFT))
        assertSame(GHInPlaceIcons.PullRequestMerged, NotificationIcons.base(pr, SubjectState.MERGED))
        assertSame(GHInPlaceIcons.PullRequestClosed, NotificationIcons.base(pr, SubjectState.CLOSED))
        assertSame("the Actions window's icon", ActionsPanel.stateIcon(RunState.FAILURE),
            NotificationIcons.base(notification(NotificationSubject.CHECK_SUITE, runState = RunState.FAILURE), null))
        assertSame(AllIcons.Actions.Execute, NotificationIcons.base(notification(NotificationSubject.CHECK_SUITE), null))
        assertSame(AllIcons.Nodes.SecurityRole, NotificationIcons.base(notification(NotificationSubject.SECURITY_ALERT), null))
    }

    fun testReasonsWithABadgeAndWithout() {
        val assigned = NotificationIcons.of(notification(NotificationSubject.ISSUE, "assign"), SubjectState.CLOSED)
        assertInstanceOf(assigned, NotificationIcons.BadgedIcon::class.java)
        assertSame(GHInPlaceIcons.IssueClosed, (assigned as NotificationIcons.BadgedIcon).base)
        assertSame("one icon per base and badge", assigned, NotificationIcons.of(notification(NotificationSubject.ISSUE, "assign"), SubjectState.CLOSED))
        for (reason in listOf("subscribed", "manual", "ci_activity", "something_new")) {
            assertSame(reason, GHInPlaceIcons.IssueOpen, NotificationIcons.of(notification(NotificationSubject.ISSUE, reason), null))
        }
        for (reason in NotificationIcons.badgedReasons) {
            val icon = NotificationIcons.of(notification(NotificationSubject.PULL_REQUEST, reason), null) as NotificationIcons.BadgedIcon
            assertTrue(reason, icon.badge.iconWidth > 0)
        }
    }

    fun testTheBadgeCutsTheBaseAwayInItsCorner() {
        val base = Square(Color.RED)
        val badge = object : Icon {
            override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) = Unit
            override fun getIconWidth() = 16
            override fun getIconHeight() = 16
        }
        val image = BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        NotificationIcons.BadgedIcon(base, badge).paintIcon(null, g, 0, 0)
        g.dispose()
        assertEquals("the base outside the badge", Color.RED.rgb, image.getRGB(3, 3))
        assertEquals("cut away under the badge", 0, image.getRGB(12, 12) ushr 24)
        assertEquals(Color.RED.rgb, image.getRGB(15, 0))
    }

    fun testTheTooltipTellsTheStateAndTheReason() {
        val renderer = NotificationsPanel.NotificationRenderer { SubjectState.MERGED }
        val list = JBList<GitHubNotification>()
        renderer.getListCellRendererComponent(list, notification(NotificationSubject.PULL_REQUEST, "review_requested"), 0, false, false)
        assertEquals("Merged pull request · Review requested · Unread", renderer.toolTipText)
        renderer.getListCellRendererComponent(list, notification(NotificationSubject.CHECK_SUITE, "ci_activity", RunState.FAILURE), 0, false, false)
        assertTrue(renderer.toolTipText, renderer.toolTipText.startsWith("Workflow run: Failed · "))
    }

    private class Square(private val color: Color) : Icon {
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            g.color = color
            g.fillRect(x, y, 16, 16)
        }
        override fun getIconWidth() = 16
        override fun getIconHeight() = 16
    }
}
