package io.github.natank25.pullrequests.review

/** The git commands the loader needs; [GitCliRunner] in production, a fake in tests. */
interface GitRunner {
    data class Result(val success: Boolean, val output: List<String>, val error: String)

    /** `git <command> <args>`; [remote] marks commands that talk to the remote (they need credentials). */
    suspend fun run(command: Command, args: List<String>, remote: Boolean = false): Result

    enum class Command { FETCH, CAT_FILE, MERGE_BASE, MERGE, WORKTREE, VERSION, LOG, REV_LIST }
}

/** What the "Files changed" tab shows. */
sealed interface ChangesResult<out C> {
    /** [from] and [to] are the commits compared; [changes] what changed between them. */
    data class Loaded<C>(val from: String, val to: String, val changes: List<C>) : ChangesResult<C>

    /** The project has no clone of the repository, so there is nothing to diff locally. */
    data object NoLocalRepository : ChangesResult<Nothing>

    data class Failed(val message: String) : ChangesResult<Nothing>
}

/** Which changes to show: the whole pull request, or one of its commits. */
sealed interface ChangesScope {
    data object All : ChangesScope
    data class Commit(val oid: String) : ChangesScope
}

/**
 * Finds a pull request's changes in the local clone: fetches its head (`refs/pull/N/head`) and base branch when
 * their commits are missing, then diffs the merge base against the head, as GitHub's "Files changed" does.
 * [diff] turns two commits into changes (`GitChangeUtils.getDiff` in production).
 */
class PullRequestChangesLoader<C>(
    private val git: GitRunner,
    private val remoteName: String,
    private val diff: suspend (from: String, to: String) -> List<C>,
) {
    suspend fun load(number: Int, baseRefName: String, baseOid: String, headOid: String, scope: ChangesScope): ChangesResult<C> {
        val missing = listOf(baseOid, headOid).filterNot { hasCommit(it) }
        if (missing.isNotEmpty()) {
            val fetch = git.run(
                GitRunner.Command.FETCH,
                listOf("--no-tags", remoteName, "refs/pull/$number/head", "refs/heads/$baseRefName"),
                remote = true,
            )
            if (!fetch.success) return ChangesResult.Failed(fetch.error.ifBlank { "git fetch failed" })
            if (missing.any { !hasCommit(it) }) {
                // The pull request moved on since it was loaded; a refresh picks up the new head.
                return ChangesResult.Failed("Commit ${missing.first().take(7)} is not on $remoteName any more; refresh the pull request")
            }
        }
        val (from, to) = when (scope) {
            ChangesScope.All -> {
                val base = git.run(GitRunner.Command.MERGE_BASE, listOf(baseOid, headOid))
                val mergeBase = base.output.firstOrNull()?.trim()
                if (!base.success || mergeBase.isNullOrEmpty()) return ChangesResult.Failed(base.error.ifBlank { "No merge base" })
                mergeBase to headOid
            }
            is ChangesScope.Commit -> "${scope.oid}^" to scope.oid
        }
        return try {
            ChangesResult.Loaded(from, to, diff(from, to))
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ChangesResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun hasCommit(oid: String): Boolean = git.run(GitRunner.Command.CAT_FILE, listOf("-e", "$oid^{commit}")).success
}
