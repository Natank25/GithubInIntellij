package io.github.natank25.pullrequests.create

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequest
import io.github.natank25.pullrequests.review.GitRunner

/**
 * Stacked pull requests: when the checked-out branch was started on another branch that has an open pull request,
 * that branch is the base to offer, so the new pull request shows only its own commits. No Swing.
 */
object StackedBase {
    /** The viewer's open pull requests in [repo], whose branches the checked-out one may sit on. */
    fun searchQuery(repo: RepoCoordinates) = "repo:${repo.fullName} is:pr is:open author:@me sort:updated-desc"

    /**
     * Of [pullRequests] (same-repository heads other than [currentBranch], known on [remote] locally), the one whose
     * head is the nearest ancestor of HEAD: the fewest commits between it and HEAD. Null when none is an ancestor.
     */
    suspend fun find(git: GitRunner, remote: String, currentBranch: String?, remoteBranches: Set<String>, pullRequests: List<PullRequest>): PullRequest? {
        var best: Pair<PullRequest, Int>? = null
        for (pr in pullRequests) {
            if (pr.headOwner != null || pr.headRefName == currentBranch || pr.headRefName !in remoteBranches) continue
            val ref = "$remote/${pr.headRefName}"
            if (!git.run(GitRunner.Command.MERGE_BASE, listOf("--is-ancestor", ref, "HEAD")).success) continue
            val count = git.run(GitRunner.Command.REV_LIST, listOf("--count", "$ref..HEAD"))
            val distance = count.output.firstOrNull()?.trim()?.toIntOrNull() ?: continue
            if (distance > 0 && (best == null || distance < best.second)) best = pr to distance
        }
        return best?.first
    }
}
