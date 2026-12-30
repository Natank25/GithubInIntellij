package io.github.natank25.notifications

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.model.GitHubNotification
import io.github.natank25.api.model.NotificationSubject
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.SubjectInfo
import io.github.natank25.api.model.SubjectState
import io.github.natank25.api.model.ThreadEvent
import io.github.natank25.api.model.ThreadEventKind
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import java.time.Instant

class ThreadActivityTest : BasePlatformTestCase() {
    private val t = Instant.parse("2026-12-30T20:00:00Z")
    private fun at(minutes: Long) = t.plusSeconds(minutes * 60)

    private fun pr(unread: Boolean = true, lastReadAt: Instant? = at(12)) = GitHubNotification(
        "1", unread, "review_requested", at(17), "Add OAuth flow", NotificationSubject.PULL_REQUEST, "octo/hello", 199,
        "https://github.com/octo/hello/pull/199", lastReadAt = lastReadAt,
    )

    private val mention205 = ThreadEvent(ThreadEventKind.MENTIONED, at(17), "alice", reference = 205, referenceRepository = "octo/hello", referenceTitle = "Refactor login")
    private val mention189 = ThreadEvent(ThreadEventKind.MENTIONED, at(14), "alice", reference = 189, referenceRepository = "octo/hello")
    private val commits = ThreadEvent(ThreadEventKind.COMMITS, at(10), "eve", count = 3)
    private val comment = ThreadEvent(ThreadEventKind.COMMENTED, at(5), "carol", excerpt = "Looks good")
    private val requested = ThreadEvent(ThreadEventKind.REVIEW_REQUESTED, at(-60), "eve", target = "me")
    private val info = SubjectInfo(SubjectState.OPEN, listOf(mention205, mention189, commits, comment, requested), totalEvents = 12)

    fun testTheSummarySaysWhatHappenedSinceTheLastRead() {
        assertEquals("Mentioned 2 times", ThreadActivity.summary(pr(), info, "me"))
        assertEquals("Mentioned 2 times, 3 new commits", ThreadActivity.summary(pr(lastReadAt = at(8)), info, "me"))
        assertEquals("Mentioned 2 times, 3 new commits and 2 more", ThreadActivity.summary(pr(lastReadAt = null), info, "me"))
        assertEquals("read: its latest event", "Mentioned in #205", ThreadActivity.summary(pr(unread = false), info, "me"))
        assertEquals("nothing new: the latest event", "Mentioned in #205", ThreadActivity.summary(pr(lastReadAt = at(30)), info, "me"))
        assertNull(ThreadActivity.summary(pr(), null, "me"))
    }

    fun testTheViewersOwnEventsAreNotNews() {
        val mine = SubjectInfo(null, listOf(commits.copy(actor = "me"), comment))
        assertEquals("New comment by carol", ThreadActivity.summary(pr(lastReadAt = null), mine, "me"))
        assertEquals("Your review requested", "Review requested from you", ThreadActivity.summary(pr(lastReadAt = null), SubjectInfo(null, listOf(requested)), "ME"))
    }

    fun testEventsInWords() {
        assertEquals("alice mentioned it in #205 \"Refactor login\"", ThreadActivity.eventText(mention205, "octo/hello", "me"))
        assertEquals("another repository's is named", "alice mentioned it in octo/web#5",
            ThreadActivity.eventText(ThreadEvent(ThreadEventKind.MENTIONED, t, "alice", reference = 5, referenceRepository = "octo/web"), "octo/hello", "me"))
        assertEquals("3 new commits by eve", ThreadActivity.eventText(commits, "octo/hello", "me"))
        assertEquals("1 new commit by you", ThreadActivity.eventText(commits.copy(actor = "me", count = 1), "octo/hello", "me"))
        assertEquals("eve asked you to review", ThreadActivity.eventText(requested, "octo/hello", "me"))
        assertEquals("Someone closed it", ThreadActivity.eventText(ThreadEvent(ThreadEventKind.CLOSED, t), "octo/hello", "me"))
    }

    fun testExpandedRowsPutTheDividerAtTheLastRead() {
        val rows = ThreadActivity.rows(info, at(12))
        assertEquals(
            listOf(
                ThreadRow.Event(mention205, true), ThreadRow.Event(mention189, true), ThreadRow.Divider(at(12)),
                ThreadRow.Event(commits, false), ThreadRow.Event(comment, false),
                // 12 events; the 4 rows shown hold 6 of them (3 commits).
                ThreadRow.More(12 - 6, newer = false),
            ),
            rows,
        )
        assertEquals("all read: the divider first", ThreadRow.Divider(at(30)), ThreadActivity.rows(info, at(30)).first())
        val never = ThreadActivity.rows(info, null)
        assertTrue("never read: no divider", never.none { it is ThreadRow.Divider })
        assertEquals(ThreadActivity.MAX_NEW, never.count { it is ThreadRow.Event && it.new })
        assertEquals(listOf(ThreadRow.Empty), ThreadActivity.rows(SubjectInfo(null), null))
    }

    fun testMoreNewEventsThanShownLeaveOutTheDivider() {
        val many = SubjectInfo(null, (1..8).map { ThreadEvent(ThreadEventKind.COMMENTED, at(it.toLong()), "carol") }, totalEvents = 8)
        val rows = ThreadActivity.rows(many, at(0))
        assertEquals(ThreadActivity.MAX_NEW + 1, rows.size)
        assertEquals(ThreadRow.More(3, newer = true), rows.last())
    }

    fun testACiNotificationsRunAndItsFailedJobs() {
        val ci = GitHubNotification("2", true, "ci_activity", at(10), "Build workflow run failed for feature/x branch",
            NotificationSubject.CHECK_SUITE, "octo/hello", null, "https://github.com/octo/hello/actions", RunState.FAILURE)
        assertEquals("Build" to "feature/x", CiRuns.workflowAndBranch(ci.title))
        fun run(id: Long, workflow: String = "Build", branch: String = "feature/x", state: RunState = RunState.FAILURE, updated: Long = 9) =
            WorkflowRun(id, workflow, "t", 1, 1, "push", state, branch, "sha", "url", null, at(0), at(updated), at(0))
        val runs = listOf(run(1, updated = 2), run(2), run(3, workflow = "Lint"), run(4, branch = "main"), run(5, state = RunState.SUCCESS),
            run(6, updated = 30))
        assertEquals(2L, CiRuns.match(ci, runs)?.id)
        fun job(name: String, state: RunState) = WorkflowJob(name.length.toLong(), name, state, null, null, "url", emptyList())
        val jobs = listOf(job("build", RunState.SUCCESS), job("test", RunState.FAILURE))
        assertEquals(listOf(ThreadRow.Job(jobs[1])), ThreadActivity.jobRows(jobs))
        assertEquals("none failed: all of them", 2, ThreadActivity.jobRows(listOf(jobs[0], job("lint", RunState.SUCCESS))).size)
    }
}
