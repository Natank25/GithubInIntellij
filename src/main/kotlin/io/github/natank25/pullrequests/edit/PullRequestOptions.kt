package io.github.natank25.pullrequests.edit

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Mergeable
import io.github.natank25.api.model.MergeQueueInfo
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.RepositoryMergeSettings

/** Which merge methods to offer and what they pre-fill. */
object MergeOptions {
    /** The repository's allowed methods, in GitHub's order (merge, squash, rebase). */
    fun methods(settings: RepositoryMergeSettings): List<MergeMethod> = MergeMethod.entries.filter { it in settings.allowedMergeMethods }

    /** The last method used if still allowed, else the viewer's default on GitHub, else the first allowed one. */
    fun initial(available: List<MergeMethod>, remembered: MergeMethod?, default: MergeMethod?): MergeMethod? =
        remembered?.takeIf { it in available } ?: default?.takeIf { it in available } ?: available.firstOrNull()

    /** The commit title GitHub would use; null for a rebase, which keeps the commits as they are. */
    fun defaultTitle(method: MergeMethod, pr: PullRequest, repo: RepoCoordinates, headOwner: String?): String? = when (method) {
        MergeMethod.MERGE -> "Merge pull request #${pr.number} from ${headOwner ?: repo.owner}/${pr.headRefName}"
        MergeMethod.SQUASH -> "${pr.title} (#${pr.number})"
        MergeMethod.REBASE -> null
    }
}

/** What the viewer can do to a pull request from its tab, given what GitHub reported. */
data class PullRequestAvailability(
    val merge: Boolean,
    val markReady: Boolean,
    val convertToDraft: Boolean,
    val close: Boolean,
    val reopen: Boolean,
    val updateBranch: Boolean,
    val deleteBranch: Boolean,
    /** Labels, assignees, milestone and reviewers. */
    val editMetadata: Boolean,
) {
    companion object {
        fun of(detail: PullRequestDetail, repo: RepoCoordinates): PullRequestAvailability {
            val pr = detail.pullRequest
            val settings = detail.repositorySettings
            val open = pr.state == PullRequestState.OPEN
            val canUpdate = detail.viewerCanUpdate
            return PullRequestAvailability(
                merge = open && !pr.isDraft && settings.viewerCanWrite && settings.allowedMergeMethods.isNotEmpty() &&
                    detail.mergeable != Mergeable.CONFLICTING,
                markReady = open && pr.isDraft && canUpdate,
                convertToDraft = open && !pr.isDraft && canUpdate,
                close = open && canUpdate,
                reopen = pr.state == PullRequestState.CLOSED && canUpdate,
                updateBranch = open && detail.mergeStateStatus == "BEHIND" && canUpdate,
                deleteBranch = !open && detail.headRefId != null && isSameRepository(detail, repo) && settings.viewerCanWrite,
                editMetadata = settings.viewerCanTriage,
            )
        }

        /**
         * What the merge queue offers instead of Merge: to add the pull request when the base branch uses a queue and
         * it could be merged, to remove it when it is in the queue (its author or a writer); null otherwise.
         */
        fun queueAction(detail: PullRequestDetail, repo: RepoCoordinates, queue: MergeQueueInfo?): QueueAction? {
            if (queue == null || !queue.enabled || detail.pullRequest.state != PullRequestState.OPEN) return null
            return when {
                queue.inQueue -> QueueAction.DEQUEUE.takeIf { detail.repositorySettings.viewerCanWrite || detail.viewerIsAuthor }
                of(detail, repo).merge -> QueueAction.ENQUEUE
                else -> null
            }
        }

        /** Whether the head branch lives in [repo] itself, not in a fork. */
        fun isSameRepository(detail: PullRequestDetail, repo: RepoCoordinates): Boolean =
            detail.headRepository?.nameWithOwner?.equals(repo.fullName, ignoreCase = true) == true
    }
}

enum class QueueAction { ENQUEUE, DEQUEUE }
