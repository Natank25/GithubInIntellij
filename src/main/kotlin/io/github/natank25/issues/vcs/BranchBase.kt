package io.github.natank25.issues.vcs

import java.time.Instant

/** Where a branch created for an issue starts. */
sealed interface BranchBase {
    /** The commit checked out now. */
    data object Head : BranchBase

    /** A local branch (`main`) or a remote-tracking one (`origin/main`). */
    data class Branch(val name: String, val remote: Boolean) : BranchBase

    /** Any revision git understands: a full or short hash, a tag, `HEAD~2`. */
    data class Commit(val revision: String) : BranchBase
}

/** One line of the commit picker. */
data class RecentCommit(val hash: String, val subject: String, val author: String, val date: Instant) {
    val shortHash: String get() = hash.take(SHORT_HASH)

    companion object {
        const val SHORT_HASH = 8
    }
}

object BranchBases {
    /** `git log` arguments for [parseLog]: the last [count] commits of every branch, newest first. */
    fun logArgs(count: Int): List<String> = listOf("--all", "--max-count=$count", "--date-order", "--format=$FORMAT")

    /** Parses `git log` output made with [logArgs]; lines that don't fit are skipped. */
    fun parseLog(lines: List<String>): List<RecentCommit> = lines.mapNotNull { line ->
        val fields = line.split(SEPARATOR, limit = 4)
        if (fields.size < 4 || fields[0].length < RecentCommit.SHORT_HASH) return@mapNotNull null
        val seconds = fields[2].toLongOrNull() ?: return@mapNotNull null
        RecentCommit(fields[0], fields[3], fields[1], Instant.ofEpochSecond(seconds))
    }

    /**
     * The branch to offer first when basing on a branch: the repository's usual default (`main`, `master`, ...),
     * local before remote, else the first one.
     */
    fun preferredBranch(local: List<String>, remote: List<String>): BranchBase.Branch? {
        for (name in DEFAULT_NAMES) {
            if (name in local) return BranchBase.Branch(name, remote = false)
            remote.firstOrNull { it.substringAfter('/') == name }?.let { return BranchBase.Branch(it, remote = true) }
        }
        return local.firstOrNull()?.let { BranchBase.Branch(it, false) } ?: remote.firstOrNull()?.let { BranchBase.Branch(it, true) }
    }

    /** Local branches first, then remote ones, each sorted by name; remote `HEAD` pointers are left out. */
    fun branchChoices(local: Collection<String>, remote: Collection<String>): List<BranchBase.Branch> =
        local.sorted().map { BranchBase.Branch(it, remote = false) } +
            remote.filterNot { it.endsWith("/HEAD") }.sorted().map { BranchBase.Branch(it, remote = true) }

    private const val SEPARATOR = '\u001f'
    private const val FORMAT = "%H%x1f%an%x1f%at%x1f%s"
    private val DEFAULT_NAMES = listOf("main", "master", "develop", "trunk")
}
