package io.github.natank25.pullrequests.review

import io.github.natank25.pullrequests.review.GitRunner.Command
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestChangesLoaderTest {
    private val base = "b".repeat(40)
    private val head = "h".repeat(40)

    /** A repository holding [commits]; a fetch adds [fetched]. */
    private class FakeGit(val commits: MutableSet<String>, val fetched: Set<String> = emptySet(), val fetchError: String? = null) : GitRunner {
        val calls = mutableListOf<Pair<Command, List<String>>>()
        var remoteCalls = 0

        override suspend fun run(command: Command, args: List<String>, remote: Boolean): GitRunner.Result {
            calls += command to args
            if (remote) remoteCalls++
            return when (command) {
                Command.CAT_FILE -> GitRunner.Result(args[1].removeSuffix("^{commit}") in commits, emptyList(), "")
                Command.FETCH -> if (fetchError != null) GitRunner.Result(false, emptyList(), fetchError)
                    else GitRunner.Result(true, emptyList(), "").also { commits += fetched }
                Command.MERGE_BASE -> GitRunner.Result(true, listOf("m".repeat(40)), "")
                else -> error("unexpected $command")
            }
        }
    }

    private fun loader(git: FakeGit, diffs: MutableList<Pair<String, String>> = mutableListOf()) =
        PullRequestChangesLoader(git, "origin") { from, to -> diffs += from to to; listOf("file.kt") }

    @Test
    fun `commits already present are not fetched`() = runBlocking {
        val git = FakeGit(mutableSetOf(base, head))
        val diffs = mutableListOf<Pair<String, String>>()
        val result = loader(git, diffs).load(7, "main", base, head, ChangesScope.All)
        assertEquals(ChangesResult.Loaded("m".repeat(40), head, listOf("file.kt")), result)
        assertTrue(git.calls.none { it.first == Command.FETCH })
        assertEquals(listOf(base, head), git.calls.single { it.first == Command.MERGE_BASE }.second)
        assertEquals(listOf("m".repeat(40) to head), diffs)
    }

    @Test
    fun `a missing head fetches the pull request ref and the base branch from the remote`() = runBlocking {
        val git = FakeGit(mutableSetOf(base), fetched = setOf(head))
        val result = loader(git).load(7, "release/1.0", base, head, ChangesScope.All)
        assertTrue(result.toString(), result is ChangesResult.Loaded)
        assertEquals(listOf("--no-tags", "origin", "refs/pull/7/head", "refs/heads/release/1.0"), git.calls.single { it.first == Command.FETCH }.second)
        assertEquals("only the fetch needs credentials", 1, git.remoteCalls)
    }

    @Test
    fun `one commit is diffed against its parent`() = runBlocking {
        val git = FakeGit(mutableSetOf(base, head))
        val diffs = mutableListOf<Pair<String, String>>()
        loader(git, diffs).load(7, "main", base, head, ChangesScope.Commit("c".repeat(40)))
        assertEquals(listOf("${"c".repeat(40)}^" to "c".repeat(40)), diffs)
        assertTrue(git.calls.none { it.first == Command.MERGE_BASE })
    }

    @Test
    fun `a failed fetch reports git's error`() = runBlocking {
        val git = FakeGit(mutableSetOf(), fetchError = "fatal: could not read from remote repository")
        assertEquals(ChangesResult.Failed("fatal: could not read from remote repository"), loader(git).load(7, "main", base, head, ChangesScope.All))
    }

    @Test
    fun `a head that is gone after fetching asks for a refresh`() = runBlocking {
        val git = FakeGit(mutableSetOf(base), fetched = emptySet())
        val result = loader(git).load(7, "main", base, head, ChangesScope.All)
        assertTrue(result.toString(), result is ChangesResult.Failed && result.message.contains("refresh"))
    }

    @Test
    fun `a failing diff is a failure, not a crash`() = runBlocking {
        val git = FakeGit(mutableSetOf(base, head))
        val result = PullRequestChangesLoader<String>(git, "origin") { _, _ -> error("bad object") }.load(7, "main", base, head, ChangesScope.All)
        assertEquals(ChangesResult.Failed("bad object"), result)
    }
}
