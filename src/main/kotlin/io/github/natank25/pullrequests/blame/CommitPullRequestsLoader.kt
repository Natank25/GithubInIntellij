package io.github.natank25.pullrequests.blame

import io.github.natank25.api.CommitPullRequestsApi
import io.github.natank25.api.model.CommitPullRequest
import java.util.concurrent.ConcurrentHashMap

/** One repository's commits to pull requests: [CommitPullRequestsApi] in production, a fake in tests. */
fun interface CommitPullRequestsSource {
    suspend fun pullRequests(oids: List<String>): Map<String, CommitPullRequestsApi.Found>
}

/**
 * Which pull request brought each commit in, asked of GitHub in batches and remembered: a pull request for good,
 * "none" for [noneTtlMillis] (a pull request may still be opened for it). No Swing.
 */
class CommitPullRequestsLoader(
    private val source: CommitPullRequestsSource,
    private val noneTtlMillis: Long = 10 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val pullRequest: CommitPullRequest?, val at: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    /** The answers for [oids] GitHub knows (null: no pull request); commits it doesn't have are left out. */
    suspend fun load(oids: Collection<String>): Map<String, CommitPullRequest?> {
        val now = clock()
        val missing = oids.distinct().filter { oid -> cache[oid]?.let { it.pullRequest == null && now - it.at > noneTtlMillis } ?: true }
        for (batch in missing.chunked(CommitPullRequestsApi.BATCH)) {
            source.pullRequests(batch).forEach { (oid, found) -> cache[oid] = Entry(found.pullRequest, now) }
        }
        return oids.mapNotNull { oid -> cache[oid]?.let { oid to it.pullRequest } }.toMap()
    }
}

/** Pull request numbers in commit subjects GitHub writes: "Title (#12)" (squash) and "Merge pull request #12 from …". */
object CommitSubjects {
    private val SQUASH = Regex("""\(#(\d+)\)\s*$""")
    private val MERGE = Regex("""^Merge pull request #(\d+) from """)

    fun pullRequestNumber(message: String): Int? {
        val subject = message.lineSequence().firstOrNull().orEmpty().trim()
        val match = MERGE.find(subject) ?: SQUASH.find(subject) ?: return null
        return match.groupValues[1].toIntOrNull()
    }
}
