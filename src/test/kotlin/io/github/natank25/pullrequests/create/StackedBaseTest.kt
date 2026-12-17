package io.github.natank25.pullrequests.create

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.pullrequests.review.GitRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class StackedBaseTest {
    private fun pr(number: Int, head: String, fork: String? = null) = PullRequest(
        id = "PR_$number", number = number, title = "PR $number", state = PullRequestState.OPEN, isDraft = false, url = "u",
        author = null, createdAt = Instant.EPOCH, updatedAt = Instant.EPOCH, closedAt = null, mergedAt = null,
        baseRefName = "main", headRefName = head, headOwner = fork, labels = emptyList(), assignees = emptyList(),
        milestone = null, commentCount = 0, reviewDecision = null, checks = null,
    )

    /** origin/a and origin/b are ancestors of HEAD, 5 and 2 commits below it; origin/c is not. */
    private val git = object : GitRunner {
        val distances = mapOf("origin/a" to 5, "origin/b" to 2)
        override suspend fun run(command: GitRunner.Command, args: List<String>, remote: Boolean): GitRunner.Result = when (command) {
            GitRunner.Command.MERGE_BASE -> GitRunner.Result(args[1] in distances, emptyList(), "")
            GitRunner.Command.REV_LIST -> GitRunner.Result(true, listOf(distances.getValue(args[1].substringBefore("..")).toString()), "")
            else -> error("unexpected $command")
        }
    }

    @Test
    fun `the nearest branch below HEAD with an open pull request`() = runBlocking {
        val branches = setOf("a", "b", "c", "mine")
        val prs = listOf(pr(1, "a"), pr(2, "b"), pr(3, "c"), pr(4, "mine"), pr(5, "b", fork = "mona"))
        assertEquals(2, StackedBase.find(git, "origin", "mine", branches, prs)?.number)
        assertEquals(1, StackedBase.find(git, "origin", "mine", branches - "b", prs)?.number)
        assertNull(StackedBase.find(git, "origin", "mine", setOf("c"), prs))
        assertEquals("repo:octo/hello is:pr is:open author:@me sort:updated-desc",
            StackedBase.searchQuery(RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")))
    }
}
