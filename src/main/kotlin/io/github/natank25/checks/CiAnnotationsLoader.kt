package io.github.natank25.checks

import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.CheckAnnotation
import io.github.natank25.api.model.CheckRun
import java.util.concurrent.ConcurrentHashMap

/** One repository's checks: [io.github.natank25.api.ChecksApi] in production, a fake in tests. */
interface ChecksSource {
    suspend fun checkRuns(sha: String): List<CheckRun>
    suspend fun annotations(checkRunId: Long): List<CheckAnnotation>
}

/** An annotation with the check run that made it. */
data class CiAnnotation(val run: CheckRun, val annotation: CheckAnnotation)

/** The check runs of commit [sha] and the annotations of the finished ones. */
data class CommitChecks(val sha: String, val runs: List<CheckRun>, val annotations: List<CiAnnotation>) {
    /** A check is still queued or running: read again soon. */
    val pending: Boolean get() = runs.any { !it.state.finished }

    /** Annotations by path, from the repository's root. */
    val byPath: Map<String, List<CiAnnotation>> by lazy { annotations.groupBy { it.annotation.path } }
}

/** Finds the checks to show in the editor and reads their annotations, each finished check run's once. No Swing. */
class CiAnnotationsLoader(private val source: ChecksSource) {
    private val cache = ConcurrentHashMap<Long, List<CheckAnnotation>>()

    /**
     * The checks of the first of [commits] (the checked-out commit, then its upstream's) that GitHub has checks
     * for; null when none has. A commit GitHub doesn't know (not pushed) is skipped.
     */
    suspend fun load(commits: List<String>): CommitChecks? {
        for (sha in commits.distinct()) {
            val runs = try {
                source.checkRuns(sha)
            } catch (e: GitHubApiException) {
                if (e.error.isUnknownCommit()) continue else throw e
            }
            if (runs.isEmpty()) continue
            val annotations = runs.filter { it.state.finished && it.annotationsCount > 0 }.flatMap { run ->
                val list = cache[run.id] ?: source.annotations(run.id).also { cache[run.id] = it }
                list.map { CiAnnotation(run, it) }
            }
            return CommitChecks(sha, runs, annotations)
        }
        return null
    }

    private fun GitHubApiError.isUnknownCommit(): Boolean =
        this is GitHubApiError.NotFound || (this is GitHubApiError.Http && status == UNPROCESSABLE)

    companion object {
        private const val UNPROCESSABLE = 422
    }
}
