package io.github.natank25.pullrequests.create

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRequestPrefillTest {
    private val one = listOf(BranchCommit("a1", "Add dark mode", "Uses the system theme.\n\nCo-authored-by: x"))
    private val two = one + BranchCommit("b2", "Fix contrast", "")

    @Test
    fun `title from the single commit, else from the branch name`() {
        assertEquals("Add dark mode", PullRequestPrefill.title(one, "feature/17-dark-mode"))
        assertEquals("Dark mode", PullRequestPrefill.title(two, "feature/17-dark-mode"))
        assertEquals("Fix crash on start", PullRequestPrefill.title(emptyList(), "fix_crash.on-start"))
        assertEquals("V2", PullRequestPrefill.readable("release/v2"))
        assertEquals("42", PullRequestPrefill.readable("42"))
    }

    @Test
    fun `body from the template, else the single commit's message, then Closes`() {
        assertEquals("## Summary\n\nCloses #17", PullRequestPrefill.body(two, "## Summary\n", 17))
        assertEquals("Uses the system theme.\n\nCo-authored-by: x\n\nCloses #17", PullRequestPrefill.body(one, null, 17))
        assertEquals("", PullRequestPrefill.body(two, null, null))
        assertEquals("Closes #3", PullRequestPrefill.body(two, "  ", 3))
    }

    @Test
    fun `no second Closes when the text already closes the issue`() {
        assertEquals("Fixes #17 for good", PullRequestPrefill.body(emptyList(), "Fixes #17 for good", 17))
        assertTrue(PullRequestPrefill.closes("resolved: #4", 4))
        assertFalse(PullRequestPrefill.closes("see #17", 17))
        assertFalse(PullRequestPrefill.closes("closes #170", 17))
    }

    @Test
    fun `refilling keeps what the user wrote`() {
        val text = PullRequestText()
        text.refill(one, "dark-mode", null, null)
        assertEquals("Add dark mode", text.title)
        text.title = "My own title"
        text.refill(two, "dark-mode", "## Summary", null)
        assertEquals("My own title", text.title)
        assertEquals("## Summary", text.body)
        text.refill(two, "dark-mode", "## Other", null)
        assertEquals("an untouched body follows the template", "## Other", text.body)
    }
}

class BranchGitOutputTest {
    @Test
    fun `parses commits with multi-line bodies`() {
        val f = BranchGitOutput.FIELD
        val r = BranchGitOutput.RECORD
        val output = "aaa${f}First${f}Line one\nLine two\n$r\nbbb${f}Second${f}$r\n".split("\n")
        assertEquals(listOf(BranchCommit("aaa", "First", "Line one\nLine two"), BranchCommit("bbb", "Second", "")), BranchGitOutput.commits(output))
        assertEquals(emptyList<BranchCommit>(), BranchGitOutput.commits(emptyList()))
    }

    @Test
    fun `log arguments list the head's commits not on the base, oldest first`() {
        val args = BranchGitOutput.logArgs("origin/main", "HEAD")
        assertEquals("--reverse", args.first())
        assertEquals("origin/main..HEAD", args.last())
    }

    @Test
    fun `ahead and behind from rev-list`() {
        assertEquals(3 to 1, BranchGitOutput.aheadBehind(listOf("1\t3")))
        assertNull(BranchGitOutput.aheadBehind(listOf("garbage")))
    }

    @Test
    fun `fork heads carry their owner`() {
        assertEquals("dark-mode", BranchGitOutput.headRefName("dark-mode", "Octo", "octo"))
        assertEquals("me:dark-mode", BranchGitOutput.headRefName("dark-mode", "me", "octo"))
    }
}

class HeadStateTest {
    private val commit = listOf(BranchCommit("a", "s", ""))

    @Test
    fun `a pushed branch with commits can be proposed`() {
        val head = HeadState("dark-mode", "octo", "dark-mode", 0, 0, commit)
        assertEquals(emptyList<HeadWarning>(), head.warnings("main", "octo"))
        assertEquals("dark-mode", head.headRefName("octo"))
    }

    @Test
    fun `warnings, and which of them block`() {
        val head = HeadState("dark-mode", null, null, 2, 0, emptyList())
        assertEquals(listOf(HeadWarning.NOT_PUSHED, HeadWarning.UNPUSHED_COMMITS, HeadWarning.NO_COMMITS), head.warnings("main", "octo"))
        assertNull(head.headRefName("octo"))
        assertEquals(listOf(HeadWarning.DETACHED), HeadState(null, null, null, 0, 0, emptyList()).warnings("main", "octo"))
        val onBase = HeadState("main", "octo", "main", 0, 1, commit).warnings("main", "octo")
        assertEquals(listOf(HeadWarning.SAME_AS_BASE, HeadWarning.BEHIND_REMOTE), onBase)
        assertFalse(HeadWarning.UNPUSHED_COMMITS in HeadState.BLOCKING)
        assertTrue(HeadWarning.SAME_AS_BASE in HeadState.BLOCKING)
    }

    @Test
    fun `a fork's branch of the same name as the base is not the base`() {
        assertEquals(emptyList<HeadWarning>(), HeadState("main", "me", "main", 0, 0, commit).warnings("main", "octo"))
        assertEquals("me:main", HeadState("main", "me", "main", 0, 0, commit).headRefName("octo"))
    }
}
