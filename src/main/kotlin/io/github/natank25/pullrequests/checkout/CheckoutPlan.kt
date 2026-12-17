package io.github.natank25.pullrequests.checkout

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.vcs.BranchNaming
import java.nio.file.Path

/**
 * How to get a pull request's head into a local branch: what to fetch, which branch, and where it starts.
 * [existing] reuses a local branch (fast-forwarded to [startPoint] when it can be); otherwise [branch] is created
 * at [startPoint], tracking it when [track] (a branch of the same repository).
 */
data class CheckoutPlan(
    val fetchArgs: List<String>,
    val branch: String,
    val startPoint: String,
    val existing: Boolean,
    val track: Boolean,
)

/** What the checkout and worktree commands need to know about the pull request. */
data class PullRequestHead(
    val number: Int,
    val headRefName: String,
    val headOid: String,
    /** The head branch lives in the base repository, not in a fork. */
    val sameRepository: Boolean,
)

object CheckoutPlans {
    const val DEFAULT_PATTERN = "pr/{number}"

    /**
     * A branch of the same repository is fetched into its remote-tracking branch and checked out as a local branch
     * of the same name tracking it, or the local branch that already tracks it. A fork's head is fetched from
     * `refs/pull/N/head` (the head branch of a fork can't be fetched from this remote) into a branch named with
     * [pattern], `pr/N` by default. [localBranches] maps each local branch to its upstream (`origin/feature`) or null.
     */
    fun plan(head: PullRequestHead, remote: String, localBranches: Map<String, String?>, pattern: String = DEFAULT_PATTERN): CheckoutPlan {
        val prBranch = BranchNaming.branchName(usable(pattern), head.number, "")
        if (!head.sameRepository) {
            return CheckoutPlan(
                fetchArgs = listOf("--no-tags", remote, "refs/pull/${head.number}/head"),
                branch = prBranch,
                startPoint = head.headOid,
                existing = prBranch in localBranches,
                track = false,
            )
        }
        val upstream = "$remote/${head.headRefName}"
        val fetch = listOf("--no-tags", remote, "+refs/heads/${head.headRefName}:refs/remotes/$upstream")
        val tracking = localBranches.entries.firstOrNull { it.value == upstream }?.key
        return when {
            tracking != null -> CheckoutPlan(fetch, tracking, upstream, existing = true, track = true)
            head.headRefName !in localBranches -> CheckoutPlan(fetch, head.headRefName, upstream, existing = false, track = true)
            // A local branch of that name follows something else: leave it alone.
            else -> CheckoutPlan(fetch, prBranch, upstream, existing = prBranch in localBranches, track = true)
        }
    }

    /** The pull request number in [branch] if it was named with [pattern], else null. */
    fun numberFromBranch(branch: String, pattern: String = DEFAULT_PATTERN): Int? = BranchNaming.issueNumber(usable(pattern), branch)

    /** [pattern] if it can name a pull request branch and be read back, else [DEFAULT_PATTERN]. */
    fun usable(pattern: String): String =
        pattern.takeIf { BranchNaming.isUsable(it) && BranchNaming.canReadBack(it) } ?: DEFAULT_PATTERN
}

/** One entry of `git worktree list --porcelain`. */
data class Worktree(val path: String, val branch: String?)

object Worktrees {
    /** Worktrees need `git worktree list --porcelain` and `add --track`, from Git 2.15. */
    private val MIN_VERSION = listOf(2, 15)

    /** Whether `git --version` output such as "git version 2.39.2" is new enough; false when unreadable. */
    fun supported(versionOutput: String): Boolean {
        val numbers = Regex("""(\d+)\.(\d+)""").find(versionOutput)?.destructured?.toList()?.map { it.toInt() } ?: return false
        return compareValues(numbers[0], MIN_VERSION[0]).let { if (it != 0) it > 0 else numbers[1] >= MIN_VERSION[1] }
    }

    fun parse(porcelain: List<String>): List<Worktree> {
        val result = mutableListOf<Worktree>()
        var path: String? = null
        var branch: String? = null
        fun flush() {
            path?.let { result += Worktree(it, branch) }
            path = null
            branch = null
        }
        for (line in porcelain) {
            when {
                line.startsWith("worktree ") -> {
                    flush()
                    path = line.removePrefix("worktree ")
                }
                line.startsWith("branch ") -> branch = line.removePrefix("branch ").removePrefix("refs/heads/")
                line.isBlank() -> flush()
            }
        }
        flush()
        return result
    }

    /** `<system dir>/reviewWorktrees/<owner>-<name>-pr-<N>`, where the bundled GitHub plugin keeps its own. */
    fun directory(systemDir: Path, repo: RepoCoordinates, number: Int): Path =
        systemDir.resolve("reviewWorktrees").resolve(BranchNaming.sanitize("${repo.owner}-${repo.name}-pr-$number"))

    /** Whether [projectDir] is the review worktree this plugin made for pull request [number] (see [directory]). */
    fun isReviewWorktree(projectDir: Path, systemDir: Path, repo: RepoCoordinates, number: Int): Boolean =
        projectDir.toAbsolutePath().normalize() == directory(systemDir, repo, number).toAbsolutePath().normalize()

    /**
     * The main working tree, from `git rev-parse --git-common-dir` run in a worktree: the main repository's `.git`
     * folder, relative to the worktree when not absolute. Null when it isn't a `.git` folder (a bare repository).
     */
    fun mainWorkTree(worktree: Path, commonDirOutput: String): Path? {
        val commonDir = worktree.resolve(commonDirOutput.trim()).normalize()
        return commonDir.parent?.takeIf { commonDir.fileName?.toString() == ".git" }
    }

    /** The `git worktree` arguments that create a worktree at [dir] on [plan]'s branch. */
    fun addArgs(plan: CheckoutPlan, dir: String): List<String> = when {
        plan.existing -> listOf("add", dir, plan.branch)
        plan.track -> listOf("add", "--track", "-b", plan.branch, dir, plan.startPoint)
        else -> listOf("add", "-b", plan.branch, dir, plan.startPoint)
    }
}
