package io.github.natank25.pullrequests.blame

import io.github.natank25.api.CommitPullRequestsApi
import io.github.natank25.api.model.CommitPullRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommitPullRequestsLoaderTest {
    private fun oid(i: Int) = i.toString().padStart(40, '0')
    private fun pr(n: Int) = CommitPullRequest(n, "PR $n", null)

    private class FakeSource(val answer: (String) -> CommitPullRequestsApi.Found?) : CommitPullRequestsSource {
        val calls = mutableListOf<List<String>>()
        override suspend fun pullRequests(oids: List<String>): Map<String, CommitPullRequestsApi.Found> {
            calls += oids
            return oids.mapNotNull { oid -> answer(oid)?.let { oid to it } }.toMap()
        }
    }

    @Test
    fun `asks in batches and remembers pull requests`() = runBlocking {
        val source = FakeSource { CommitPullRequestsApi.Found(pr(it.trimStart('0').toInt())) }
        val loader = CommitPullRequestsLoader(source)
        val oids = (1..30).map(::oid)
        val found = loader.load(oids)
        assertEquals(listOf(25, 5), source.calls.map { it.size })
        assertEquals(pr(30), found[oid(30)])
        loader.load(oids)
        assertEquals(2, source.calls.size)
    }

    @Test
    fun `none is asked again after a while, unknown commits every time`() = runBlocking {
        var now = 0L
        val source = FakeSource { if (it == oid(1)) CommitPullRequestsApi.Found(null) else null }
        val loader = CommitPullRequestsLoader(source, noneTtlMillis = 1000, clock = { now })
        val found = loader.load(listOf(oid(1), oid(2)))
        assertEquals(setOf(oid(1)), found.keys)
        assertNull(found[oid(1)])
        loader.load(listOf(oid(1), oid(2)))
        assertEquals(listOf(oid(2)), source.calls.last())
        now = 2000
        loader.load(listOf(oid(1)))
        assertEquals(listOf(oid(1)), source.calls.last())
    }

    @Test
    fun `numbers in GitHub's merge and squash subjects`() {
        assertEquals(12, CommitSubjects.pullRequestNumber("Add dark theme (#12)\n\n* wip"))
        assertEquals(34, CommitSubjects.pullRequestNumber("Merge pull request #34 from mona/dark-theme\n\nAdd dark theme"))
        assertNull(CommitSubjects.pullRequestNumber("Fix #12 crash"))
        assertNull(CommitSubjects.pullRequestNumber("Body only\n\n(#12)"))
    }

    @Test
    fun `GitHub's answers win over the subjects'`() {
        val merged = PullRequestBlameColumn.merge(
            mapOf("a" to CommitPullRequest(1, null, null), "b" to CommitPullRequest(2, null, null), "c" to CommitPullRequest(3, null, null)),
            mapOf("a" to pr(10), "b" to null),
        )
        assertEquals(mapOf("a" to pr(10), "c" to CommitPullRequest(3, null, null)), merged)
    }
}
