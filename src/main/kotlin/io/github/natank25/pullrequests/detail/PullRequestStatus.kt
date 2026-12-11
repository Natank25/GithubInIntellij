package io.github.natank25.pullrequests.detail

import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState

/** The plain-text status lines of a pull request tab. */
object PullRequestStatus {
    enum class Level { OK, WARNING, ERROR, INFO }

    data class Line(val text: String, val level: Level)

    /** Whether it can be merged, or null once merged or closed. */
    fun merge(detail: PullRequestDetail): Line? {
        val pr = detail.pullRequest
        if (pr.state != PullRequestState.OPEN) return null
        if (pr.isDraft) return Line(MyMessageBundle.message("pr.status.draft"), Level.INFO)
        if (detail.mergeable == Mergeable.CONFLICTING) return Line(MyMessageBundle.message("pr.status.conflicts"), Level.ERROR)
        return when (detail.mergeStateStatus) {
            "CLEAN", "HAS_HOOKS" -> Line(MyMessageBundle.message("pr.status.clean"), Level.OK)
            "BEHIND" -> Line(MyMessageBundle.message("pr.status.behind", pr.baseRefName), Level.WARNING)
            "BLOCKED" -> Line(MyMessageBundle.message("pr.status.blocked"), Level.WARNING)
            "UNSTABLE" -> Line(MyMessageBundle.message("pr.status.unstable"), Level.WARNING)
            "DIRTY" -> Line(MyMessageBundle.message("pr.status.conflicts"), Level.ERROR)
            else -> Line(MyMessageBundle.message("pr.status.unknown"), Level.INFO)
        }
    }

    /** E.g. "2 failing, 1 pending, 5 successful checks"; null without checks. */
    fun checks(checks: List<Check>): Line? {
        if (checks.isEmpty()) return null
        val count = checks.groupingBy { it.state }.eachCount()
        val parts = listOfNotNull(
            count[CheckState.FAILURE]?.let { MyMessageBundle.message("pr.status.checks.failing", it) },
            count[CheckState.PENDING]?.let { MyMessageBundle.message("pr.status.checks.pending", it) },
            count[CheckState.SUCCESS]?.let { MyMessageBundle.message("pr.status.checks.successful", it) },
            count[CheckState.NEUTRAL]?.let { MyMessageBundle.message("pr.status.checks.skipped", it) },
        )
        val level = when {
            CheckState.FAILURE in count -> Level.ERROR
            CheckState.PENDING in count -> Level.WARNING
            else -> Level.OK
        }
        return Line(MyMessageBundle.message("pr.status.checks", parts.joinToString(", ")), level)
    }

    /** Failing first, then pending, then the rest, each by name. */
    fun sortedChecks(checks: List<Check>): List<Check> = checks.sortedWith(
        compareBy<Check> { listOf(CheckState.FAILURE, CheckState.PENDING, CheckState.SUCCESS, CheckState.NEUTRAL).indexOf(it.state) }
            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name },
    )
}
