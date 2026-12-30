package io.github.natank25.notifications

import com.intellij.icons.AllIcons
import com.intellij.openapi.util.IconLoader
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsPanel
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.ThreadEventKind
import io.github.natank25.ui.GHInPlaceIcons
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Rectangle2D
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon

/**
 * A notification's icon: what it is about in its state now (an issue open, closed or not planned; a pull request
 * open, draft, merged or closed; a workflow run's result), with a badge in the corner for why it came (assigned,
 * mentioned, review requested, ...).
 */
object NotificationIcons {
    private fun badge(name: String): Icon = IconLoader.getIcon("/icons/badges/$name.svg", NotificationIcons::class.java.classLoader)

    /** GitHub's reasons with a badge; the others (subscribed, manual, CI activity) add nothing to the base icon. */
    private val BADGES: Map<String, Icon> by lazy {
        mapOf(
            "assign" to badge("assign"),
            "team_mention" to badge("teamMention"),
            "review_requested" to badge("reviewRequested"),
            "mention" to badge("mention"),
            "comment" to badge("comment"),
            "author" to badge("author"),
            "state_change" to badge("stateChange"),
            "security_alert" to badge("securityAlert"),
            "approval_requested" to badge("approvalRequested"),
            "invitation" to badge("invitation"),
        )
    }

    private val badged = ConcurrentHashMap<Pair<Icon, Icon>, Icon>()

    /** The reasons that get a badge. */
    internal val badgedReasons: Set<String> get() = BADGES.keys

    fun of(notification: GitHubNotification, state: SubjectState?): Icon {
        val base = base(notification, state)
        val badge = BADGES[notification.reason] ?: return base
        return badged.computeIfAbsent(base to badge) { BadgedIcon(base, badge) }
    }

    internal fun base(notification: GitHubNotification, state: SubjectState?): Icon = when (notification.subject) {
        NotificationSubject.ISSUE -> when (state) {
            SubjectState.CLOSED -> GHInPlaceIcons.IssueClosed
            SubjectState.NOT_PLANNED -> GHInPlaceIcons.IssueNotPlanned
            else -> GHInPlaceIcons.IssueOpen
        }
        NotificationSubject.PULL_REQUEST -> when (state) {
            SubjectState.DRAFT -> GHInPlaceIcons.PullRequestDraft
            SubjectState.MERGED -> GHInPlaceIcons.PullRequestMerged
            SubjectState.CLOSED -> GHInPlaceIcons.PullRequestClosed
            else -> GHInPlaceIcons.PullRequestOpen
        }
        NotificationSubject.CHECK_SUITE -> notification.runState?.let(ActionsPanel::stateIcon) ?: AllIcons.Actions.Execute
        NotificationSubject.RELEASE -> AllIcons.Nodes.Tag
        NotificationSubject.DISCUSSION -> GHInPlaceIcons.Comment
        NotificationSubject.COMMIT -> AllIcons.Vcs.CommitNode
        NotificationSubject.SECURITY_ALERT -> AllIcons.Nodes.SecurityRole
        NotificationSubject.OTHER -> AllIcons.General.Information
    }

    /** An event's icon under an expanded notification about [subject]. */
    fun eventIcon(kind: ThreadEventKind, subject: NotificationSubject): Icon = when (kind) {
        ThreadEventKind.MENTIONED -> AllIcons.Ide.Link
        ThreadEventKind.COMMENTED, ThreadEventKind.REVIEWED -> GHInPlaceIcons.Comment
        ThreadEventKind.APPROVED -> AllIcons.Actions.Checked
        ThreadEventKind.CHANGES_REQUESTED -> AllIcons.General.Error
        ThreadEventKind.COMMITS -> AllIcons.Vcs.CommitNode
        ThreadEventKind.FORCE_PUSHED -> AllIcons.Vcs.Push
        ThreadEventKind.MERGED -> GHInPlaceIcons.PullRequestMerged
        ThreadEventKind.CLOSED -> if (subject == NotificationSubject.ISSUE) GHInPlaceIcons.IssueClosed else GHInPlaceIcons.PullRequestClosed
        ThreadEventKind.REOPENED -> if (subject == NotificationSubject.ISSUE) GHInPlaceIcons.IssueOpen else GHInPlaceIcons.PullRequestOpen
        ThreadEventKind.ASSIGNED -> AllIcons.General.User
        ThreadEventKind.REVIEW_REQUESTED -> AllIcons.Actions.Show
        ThreadEventKind.READY_FOR_REVIEW -> GHInPlaceIcons.PullRequestOpen
        ThreadEventKind.CONVERTED_TO_DRAFT -> GHInPlaceIcons.PullRequestDraft
    }

    /** What the base icon shows, in words, for the tooltip; null when it shows only the kind. */
    fun stateText(notification: GitHubNotification, state: SubjectState?): String? = when (notification.subject) {
        NotificationSubject.ISSUE, NotificationSubject.PULL_REQUEST -> state?.let {
            val kind = if (notification.subject == NotificationSubject.ISSUE) "issue" else "pr"
            MyMessageBundle.message("notifications.state.$kind.${it.name.lowercase()}")
        }
        NotificationSubject.CHECK_SUITE -> notification.runState?.let { MyMessageBundle.message("notifications.state.run", ActionsPanel.stateText(it)) }
        else -> null
    }

    /** [base] with [badge] over its bottom-right corner, the base cut away in a circle under the badge. */
    internal class BadgedIcon(val base: Icon, val badge: Icon) : Icon {
        override fun getIconWidth() = base.iconWidth
        override fun getIconHeight() = base.iconHeight

        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val w = iconWidth.toDouble()
            val h = iconHeight.toDouble()
            val cut = Area(Rectangle2D.Double(x.toDouble(), y.toDouble(), w, h)).apply {
                // The badge's circle in the 16 px design: centered at (12, 12), radius 4.7.
                subtract(Area(Ellipse2D.Double(x + w * 7.3 / 16, y + h * 7.3 / 16, w * 9.4 / 16, h * 9.4 / 16)))
            }
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.clip(cut)
                base.paintIcon(c, g2, x, y)
            } finally {
                g2.dispose()
            }
            badge.paintIcon(c, g, x + (iconWidth - badge.iconWidth) / 2, y + (iconHeight - badge.iconHeight) / 2)
        }
    }
}
