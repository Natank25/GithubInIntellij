package io.github.natank25.pullrequests.checkout

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.pullrequests.review.GitRunner
import io.github.natank25.pullrequests.review.GitRunner.Command
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

class CheckoutPlanTest {
    private val oid = "a".repeat(40)
    private val sameRepo = PullRequestHead(7, "dark-mode", oid, sameRepository = true)
    private val fork = PullRequestHead(7, "dark-mode", oid, sameRepository = false)

    @Test
    fun `a branch of the same repository is fetched into origin and tracked under its own name`() {
        val plan = CheckoutPlans.plan(sameRepo, "origin", mapOf("main" to "origin/main"))
        assertEquals(listOf("--no-tags", "origin", "+refs/heads/dark-mode:refs/remotes/origin/dark-mode"), plan.fetchArgs)
        assertEquals(CheckoutPlan(plan.fetchArgs, "dark-mode", "origin/dark-mode", existing = false, track = true), plan)
    }

    @Test
    fun `a local branch already tracking it is reused, whatever its name`() {
        val plan = CheckoutPlans.plan(sameRepo, "origin", mapOf("my-copy" to "origin/dark-mode", "dark-mode" to null))
        assertEquals("my-copy", plan.branch)
        assertTrue(plan.existing)
    }

    @Test
    fun `a local branch of that name following something else is left alone`() {
        val plan = CheckoutPlans.plan(sameRepo, "origin", mapOf("dark-mode" to "upstream/other"))
        assertEquals("pr/7", plan.branch)
        assertFalse(plan.existing)
        assertEquals("origin/dark-mode", plan.startPoint)
    }

    @Test
    fun `a fork's head comes from refs pull and goes into pr N at the head commit`() {
        val plan = CheckoutPlans.plan(fork, "origin", emptyMap())
        assertEquals(CheckoutPlan(listOf("--no-tags", "origin", "refs/pull/7/head"), "pr/7", oid, existing = false, track = false), plan)
        assertTrue(CheckoutPlans.plan(fork, "origin", mapOf("pr/7" to null)).existing)
    }

    @Test
    fun `the fork pattern is configurable and falls back without number`() {
        assertEquals("review/7", CheckoutPlans.plan(fork, "origin", emptyMap(), "review/{number}").branch)
        assertEquals("pr/7", CheckoutPlans.plan(fork, "origin", emptyMap(), "review").branch)
        assertEquals(7, CheckoutPlans.numberFromBranch("review/7", "review/{number}"))
        assertEquals(12, CheckoutPlans.numberFromBranch("pr/12"))
        assertNull(CheckoutPlans.numberFromBranch("feature/12-x"))
    }
}

class WorktreesTest {
    @Test
    fun `git versions from 2 15`() {
        assertTrue(Worktrees.supported("git version 2.39.2"))
        assertTrue(Worktrees.supported("git version 2.15.0.windows.1"))
        assertTrue(Worktrees.supported("git version 3.0.0"))
        assertFalse(Worktrees.supported("git version 2.14.9"))
        assertFalse(Worktrees.supported("nonsense"))
    }

    @Test
    fun `parses the porcelain list, detached and bare entries included`() {
        val lines = listOf(
            "worktree /work/hello", "HEAD abc", "branch refs/heads/main", "",
            "worktree /sys/reviewWorktrees/octo-hello-pr-7", "HEAD def", "branch refs/heads/pr/7", "",
            "worktree /tmp/detached", "HEAD 123", "detached",
        )
        assertEquals(
            listOf(Worktree("/work/hello", "main"), Worktree("/sys/reviewWorktrees/octo-hello-pr-7", "pr/7"), Worktree("/tmp/detached", null)),
            Worktrees.parse(lines),
        )
    }

    @Test
    fun `directory under the system folder`() {
        val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
        assertEquals(Path.of("/sys/reviewWorktrees/octo-hello-pr-7"), Worktrees.directory(Path.of("/sys"), repo, 7))
    }

    @Test
    fun `add arguments for a new tracking branch, a fork branch and an existing one`() {
        val tracking = CheckoutPlan(emptyList(), "dark-mode", "origin/dark-mode", existing = false, track = true)
        assertEquals(listOf("add", "--track", "-b", "dark-mode", "/d", "origin/dark-mode"), Worktrees.addArgs(tracking, "/d"))
        assertEquals(listOf("add", "-b", "pr/7", "/d", "abc"), Worktrees.addArgs(CheckoutPlan(emptyList(), "pr/7", "abc", false, false), "/d"))
        assertEquals(listOf("add", "/d", "pr/7"), Worktrees.addArgs(CheckoutPlan(emptyList(), "pr/7", "abc", true, false), "/d"))
    }
}

class CheckoutStepsTest {
    private class FakeGit(private val answers: (Command, List<String>) -> GitRunner.Result) : GitRunner {
        val calls = mutableListOf<Triple<Command, List<String>, Boolean>>()
        override suspend fun run(command: Command, args: List<String>, remote: Boolean): GitRunner.Result {
            calls += Triple(command, args, remote)
            return answers(command, args)
        }
    }

    private fun ok(vararg output: String) = GitRunner.Result(true, output.toList(), "")
    private fun fail(error: String) = GitRunner.Result(false, emptyList(), error)
    private val existing = CheckoutPlan(listOf("--no-tags", "origin", "refs/pull/7/head"), "pr/7", "abc", existing = true, track = false)

    @Test
    fun `fetch talks to the remote and reports git's error`() = runBlocking {
        val git = FakeGit { _, _ -> fail("fatal: couldn't find remote ref") }
        assertEquals("fatal: couldn't find remote ref", CheckoutSteps(git).fetch(existing))
        assertTrue(git.calls.single().third)
    }

    @Test
    fun `fast-forward merges the checked-out branch and fetches into another`() = runBlocking {
        val git = FakeGit { _, _ -> ok() }
        val steps = CheckoutSteps(git)
        assertTrue(steps.fastForward(existing, isCurrent = true))
        assertTrue(steps.fastForward(existing, isCurrent = false))
        assertEquals(listOf(Command.MERGE to listOf("--ff-only", "abc"), Command.FETCH to listOf(".", "abc:refs/heads/pr/7")),
            git.calls.map { it.first to it.second })
        assertTrue("a new branch needs no fast-forward", steps.fastForward(existing.copy(existing = false), isCurrent = false))
        assertEquals(2, git.calls.size)
    }

    @Test
    fun `a worktree that has the branch is reused`() = runBlocking {
        val git = FakeGit { _, _ -> ok("worktree /w/main", "branch refs/heads/main", "", "worktree /w/pr7", "branch refs/heads/pr/7") }
        assertEquals(CheckoutSteps.WorktreeResult.Existing("/w/pr7"), CheckoutSteps(git).worktree(existing, "/new"))
        assertEquals(1, git.calls.size)
    }

    @Test
    fun `otherwise the branch is fast-forwarded and a worktree added`() = runBlocking {
        val git = FakeGit { command, _ -> if (command == Command.FETCH) fail("non-fast-forward") else ok("worktree /w/main", "branch refs/heads/main") }
        assertEquals(CheckoutSteps.WorktreeResult.Created("/new", fastForwarded = false), CheckoutSteps(git).worktree(existing, "/new"))
        assertEquals(listOf("add", "/new", "pr/7"), git.calls.last().second)
    }

    @Test
    fun `git version decides worktree support`() = runBlocking {
        assertTrue(CheckoutSteps(FakeGit { _, _ -> ok("git version 2.43.0") }).worktreesSupported())
        assertFalse(CheckoutSteps(FakeGit { _, _ -> ok("git version 2.7.4") }).worktreesSupported())
    }

    @Test
    fun `only the plugin's own review worktree folder counts, and the main tree is found from git's common dir`() {
        val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "o", "r")
        val system = Path.of("/ide/system")
        assertTrue(Worktrees.isReviewWorktree(Path.of("/ide/system/reviewWorktrees/../reviewWorktrees/o-r-pr-7"), system, repo, 7))
        assertFalse(Worktrees.isReviewWorktree(Path.of("/ide/system/reviewWorktrees/o-r-pr-8"), system, repo, 7))
        assertFalse(Worktrees.isReviewWorktree(Path.of("/home/me/project"), system, repo, 7))

        val worktree = Path.of("/ide/system/reviewWorktrees/o-r-pr-7")
        assertEquals(Path.of("/home/me/project"), Worktrees.mainWorkTree(worktree, "/home/me/project/.git\n"))
        assertEquals(Path.of("/ide/system/main"), Worktrees.mainWorkTree(worktree, "../../main/.git"))
        assertNull("bare repository", Worktrees.mainWorkTree(worktree, "/srv/repo.git"))
    }
}
