package io.github.natank25.pullrequests.checkout

import io.github.natank25.pullrequests.review.GitRunner
import io.github.natank25.pullrequests.review.GitRunner.Command

/** The git steps of "Check Out" and "Open in Worktree", apart from the checkout itself (done by the IDE's Git). */
class CheckoutSteps(private val git: GitRunner) {
    /** Fetches the pull request's head; the error text, or null on success. */
    suspend fun fetch(plan: CheckoutPlan): String? {
        val result = git.run(Command.FETCH, plan.fetchArgs, remote = true)
        return if (result.success) null else result.error.ifBlank { "git fetch failed" }
    }

    /**
     * Moves an existing branch forward to the pull request's head, only when that loses nothing: `merge --ff-only`
     * on the checked-out branch, `fetch . <head>:<branch>` (refused unless a fast-forward) on another. False when the
     * branch has commits of its own; it is then left as it is.
     */
    suspend fun fastForward(plan: CheckoutPlan, isCurrent: Boolean): Boolean {
        if (!plan.existing) return true
        val result = if (isCurrent) git.run(Command.MERGE, listOf("--ff-only", plan.startPoint))
            else git.run(Command.FETCH, listOf(".", "${plan.startPoint}:refs/heads/${plan.branch}"))
        return result.success
    }

    sealed interface WorktreeResult {
        /** A worktree already had the branch checked out. */
        data class Existing(val path: String) : WorktreeResult
        data class Created(val path: String, val fastForwarded: Boolean) : WorktreeResult
        data class Failed(val message: String) : WorktreeResult
    }

    /** Whether this Git can make worktrees. */
    suspend fun worktreesSupported(): Boolean {
        val result = git.run(Command.VERSION, emptyList())
        return result.success && Worktrees.supported(result.output.joinToString(" "))
    }

    /** After [fetch]: reuses the worktree that has the branch, else adds one at [dir]. */
    suspend fun worktree(plan: CheckoutPlan, dir: String): WorktreeResult {
        val list = git.run(Command.WORKTREE, listOf("list", "--porcelain"))
        if (!list.success) return WorktreeResult.Failed(list.error.ifBlank { "git worktree list failed" })
        Worktrees.parse(list.output).firstOrNull { it.branch == plan.branch }?.let { return WorktreeResult.Existing(it.path) }
        val fastForwarded = fastForward(plan, isCurrent = false)
        val add = git.run(Command.WORKTREE, Worktrees.addArgs(plan, dir))
        return if (add.success) WorktreeResult.Created(dir, fastForwarded)
            else WorktreeResult.Failed(add.error.ifBlank { "git worktree add failed" })
    }
}
