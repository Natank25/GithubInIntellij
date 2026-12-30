package io.github.natank25.notifications

import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import java.time.Instant

/** A line under an expanded notification. */
sealed interface ThreadRow {
    /** [new]: after the last read the row was expanded with. */
    data class Event(val event: ThreadEvent, val new: Boolean) : ThreadRow

    /** Between the new events and the ones already seen. */
    data class Divider(val lastReadAt: Instant) : ThreadRow

    /** [count] events not shown, [newer] when some of them are new: the tab shows them. */
    data class More(val count: Int, val newer: Boolean) : ThreadRow

    data class Job(val job: WorkflowJob) : ThreadRow

    data object Empty : ThreadRow
}

/**
 * What happened on a notification's thread, in words: the row's summary of what is new ("Mentioned in #205, 3 new
 * commits") and the lines of an expanded notification. GitHub's `reason` is why the user follows the thread, not
 * what happened on it; this comes from the thread's timeline. No Swing.
 */
object ThreadActivity {
    const val MAX_NEW = 5
    const val CONTEXT = 2

    /**
     * What is new on [notification]: the kinds of others' events since its last read (all when never read), newest
     * first, two of them then "and N more"; for a read thread, or nothing new, its latest event by someone else.
     * Null without such events.
     */
    fun summary(notification: GitHubNotification, info: SubjectInfo?, viewer: String?): String? {
        val others = info?.events.orEmpty().filterNot { isViewer(it.actor, viewer) }
        if (others.isEmpty()) return null
        val lastRead = notification.lastReadAt
        val newer = if (notification.unread) others.filter { lastRead == null || it.at > lastRead } else emptyList()
        val texts = newer.ifEmpty { others.take(1) }.groupBy { it.kind }.map { (kind, events) -> shortText(kind, events, notification.repository, viewer) }
        return when (texts.size) {
            1 -> texts[0]
            2 -> MyMessageBundle.message("notifications.summary.two", texts[0], texts[1])
            else -> MyMessageBundle.message("notifications.summary.more", MyMessageBundle.message("notifications.summary.two", texts[0], texts[1]), texts.size - 2)
        }
    }

    /**
     * The lines of an expanded thread read with [lastReadAt]: the new events (at most [MAX_NEW]), then a divider and the
     * last [CONTEXT] already seen, then how many more the tab has. Never read: every event is new, with no divider.
     */
    fun rows(info: SubjectInfo, lastReadAt: Instant?): List<ThreadRow> {
        val events = info.events
        if (events.isEmpty()) return listOf(ThreadRow.Empty)
        val new = events.filter { lastReadAt == null || it.at > lastReadAt }
        val old = events.drop(new.size)
        val rows = mutableListOf<ThreadRow>()
        val shown = mutableListOf<ThreadEvent>()
        new.take(MAX_NEW).forEach { rows += ThreadRow.Event(it, true); shown += it }
        val newer = new.size > MAX_NEW
        if (!newer && lastReadAt != null) {
            rows += ThreadRow.Divider(lastReadAt)
            old.take(CONTEXT).forEach { rows += ThreadRow.Event(it, false); shown += it }
        }
        val hidden = info.totalEvents - shown.sumOf { if (it.kind == ThreadEventKind.COMMITS) it.count else 1 }
        if (hidden > 0) rows += ThreadRow.More(hidden, newer)
        return rows
    }

    /** A CI notification's lines: the run's failed and cancelled jobs, or all of them when none failed. */
    fun jobRows(jobs: List<WorkflowJob>): List<ThreadRow> {
        val failed = jobs.filter { it.state == RunState.FAILURE || it.state == RunState.CANCELLED }
        return failed.ifEmpty { jobs }.map { ThreadRow.Job(it) }.ifEmpty { listOf(ThreadRow.Empty) }
    }

    /** An event as a line: "alice mentioned it in #205 "Refactor login"", "3 new commits by eve". */
    fun eventText(event: ThreadEvent, repository: String, viewer: String?): String {
        val actor = actorName(event.actor, viewer)
        val target = event.target?.let { if (isViewer(it, viewer)) MyMessageBundle.message("notifications.event.you.object") else it }.orEmpty()
        return when (event.kind) {
            ThreadEventKind.MENTIONED -> {
                val reference = referenceText(event, repository)
                event.referenceTitle?.let { MyMessageBundle.message("notifications.event.mentioned.title", actor, reference, it) }
                    ?: MyMessageBundle.message("notifications.event.mentioned", actor, reference)
            }
            ThreadEventKind.COMMENTED -> MyMessageBundle.message("notifications.event.commented", actor)
            ThreadEventKind.APPROVED -> MyMessageBundle.message("notifications.event.approved", actor)
            ThreadEventKind.CHANGES_REQUESTED -> MyMessageBundle.message("notifications.event.changes", actor)
            ThreadEventKind.REVIEWED -> MyMessageBundle.message("notifications.event.reviewed", actor)
            ThreadEventKind.COMMITS -> MyMessageBundle.message("notifications.event.commits", event.count,
                if (isViewer(event.actor, viewer)) MyMessageBundle.message("notifications.event.you.object") else event.actor ?: MyMessageBundle.message("notifications.event.someone.object"))
            ThreadEventKind.FORCE_PUSHED -> MyMessageBundle.message("notifications.event.force.pushed", actor)
            ThreadEventKind.MERGED -> MyMessageBundle.message("notifications.event.merged", actor)
            ThreadEventKind.CLOSED -> MyMessageBundle.message("notifications.event.closed", actor)
            ThreadEventKind.REOPENED -> MyMessageBundle.message("notifications.event.reopened", actor)
            ThreadEventKind.ASSIGNED -> MyMessageBundle.message("notifications.event.assigned", actor, target)
            ThreadEventKind.REVIEW_REQUESTED -> MyMessageBundle.message("notifications.event.review.requested", actor, target)
            ThreadEventKind.READY_FOR_REVIEW -> MyMessageBundle.message("notifications.event.ready", actor)
            ThreadEventKind.CONVERTED_TO_DRAFT -> MyMessageBundle.message("notifications.event.draft", actor)
        }
    }

    /** [events] of one [kind], newest first, in a few words for the summary. */
    private fun shortText(kind: ThreadEventKind, events: List<ThreadEvent>, repository: String, viewer: String?): String {
        val first = events.first()
        val actor = first.actor ?: MyMessageBundle.message("notifications.event.someone.object")
        val target = first.target?.let { if (isViewer(it, viewer)) MyMessageBundle.message("notifications.event.you.object") else it }.orEmpty()
        return when (kind) {
            ThreadEventKind.MENTIONED -> if (events.size == 1) MyMessageBundle.message("notifications.summary.mentioned", referenceText(first, repository))
            else MyMessageBundle.message("notifications.summary.mentioned.many", events.size)
            ThreadEventKind.COMMENTED -> if (events.size == 1) MyMessageBundle.message("notifications.summary.commented", actor)
            else MyMessageBundle.message("notifications.summary.commented.many", events.size)
            ThreadEventKind.COMMITS -> MyMessageBundle.message("notifications.summary.commits", events.sumOf { it.count })
            ThreadEventKind.APPROVED -> MyMessageBundle.message("notifications.summary.approved", actor)
            ThreadEventKind.CHANGES_REQUESTED -> MyMessageBundle.message("notifications.summary.changes", actor)
            ThreadEventKind.REVIEWED -> MyMessageBundle.message("notifications.summary.reviewed", actor)
            ThreadEventKind.FORCE_PUSHED -> MyMessageBundle.message("notifications.summary.force.pushed", actor)
            ThreadEventKind.MERGED -> MyMessageBundle.message("notifications.summary.merged", actor)
            ThreadEventKind.CLOSED -> MyMessageBundle.message("notifications.summary.closed", actor)
            ThreadEventKind.REOPENED -> MyMessageBundle.message("notifications.summary.reopened", actor)
            ThreadEventKind.ASSIGNED -> MyMessageBundle.message("notifications.summary.assigned", target)
            ThreadEventKind.REVIEW_REQUESTED -> MyMessageBundle.message("notifications.summary.review.requested", target)
            ThreadEventKind.READY_FOR_REVIEW -> MyMessageBundle.message("notifications.summary.ready")
            ThreadEventKind.CONVERTED_TO_DRAFT -> MyMessageBundle.message("notifications.summary.draft")
        }
    }

    /** "#205" in the thread's own repository, else "owner/name#205". */
    private fun referenceText(event: ThreadEvent, repository: String): String {
        val number = event.reference?.let { "#$it" }.orEmpty()
        val other = event.referenceRepository?.takeUnless { it.equals(repository, ignoreCase = true) }
        return if (other != null) "$other$number" else number
    }

    private fun actorName(actor: String?, viewer: String?): String = when {
        isViewer(actor, viewer) -> MyMessageBundle.message("notifications.event.you")
        actor == null -> MyMessageBundle.message("notifications.event.someone")
        else -> actor
    }

    private fun isViewer(login: String?, viewer: String?) = login != null && viewer != null && login.equals(viewer, ignoreCase = true)
}

/**
 * Which workflow run a CI notification is about. GitHub gives such a notification no address, only a title such as
 * "Build workflow run failed for main branch", so the run is the newest finished one of that workflow and branch,
 * with that result, not newer than the notification. No Swing.
 */
object CiRuns {
    private val TITLE = Regex("""^(.+?) workflow run (?:was )?\S+ for (.+) branch$""", RegexOption.IGNORE_CASE)

    /** The workflow's name and the branch from a CI notification's title; null when it doesn't say. */
    fun workflowAndBranch(title: String): Pair<String, String>? = TITLE.find(title.trim())?.let { it.groupValues[1] to it.groupValues[2] }

    fun match(notification: GitHubNotification, runs: List<WorkflowRun>): WorkflowRun? {
        val (workflow, branch) = workflowAndBranch(notification.title) ?: return null
        val latest = notification.updatedAt.plusSeconds(SLACK_SECONDS)
        return runs.filter {
            it.workflow == workflow && it.branch == branch && it.state.finished &&
                (notification.runState == null || it.state == notification.runState) && !it.updatedAt.isAfter(latest)
        }.maxByOrNull { it.updatedAt }
    }

    /** A run's own time and the notification's can differ by a little. */
    private const val SLACK_SECONDS = 120L
}
