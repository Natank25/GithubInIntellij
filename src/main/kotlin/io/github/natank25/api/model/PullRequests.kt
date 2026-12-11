package io.github.natank25.api.model

import java.time.Instant

enum class PullRequestState { OPEN, CLOSED, MERGED }

/** GitHub's summary of the reviews a pull request needs and got; null when the branch needs no review. */
enum class ReviewDecision { APPROVED, CHANGES_REQUESTED, REVIEW_REQUIRED }

/** Combined state of the head commit's checks and statuses. */
enum class ChecksState {
    SUCCESS, FAILURE, PENDING;

    companion object {
        /** GitHub's `StatusState`: ERROR counts as a failure, EXPECTED (a required check not reported) as pending. */
        fun fromStatusState(value: String?): ChecksState? = when (value) {
            "SUCCESS" -> SUCCESS
            "FAILURE", "ERROR" -> FAILURE
            "PENDING", "EXPECTED" -> PENDING
            else -> null
        }
    }
}

data class PullRequest(
    val id: String,
    val number: Int,
    val title: String,
    val state: PullRequestState,
    val isDraft: Boolean,
    val url: String,
    /** Null when the author's account was deleted ("ghost"). */
    val author: Actor?,
    val createdAt: Instant,
    val updatedAt: Instant,
    val closedAt: Instant?,
    val mergedAt: Instant?,
    val baseRefName: String,
    val headRefName: String,
    /** The fork owner's login when the head branch lives in another repository, else null. */
    val headOwner: String?,
    val labels: List<Label>,
    val assignees: List<Actor>,
    val milestone: Milestone?,
    val commentCount: Int,
    val reviewDecision: ReviewDecision?,
    /** Null when the head commit has no checks or statuses. */
    val checks: ChecksState?,
) {
    /** The head branch as GitHub shows it: `owner:branch` for forks. */
    val headLabel: String get() = headOwner?.let { "$it:$headRefName" } ?: headRefName
}
