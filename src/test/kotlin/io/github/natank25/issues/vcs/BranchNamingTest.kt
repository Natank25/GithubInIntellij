package io.github.natank25.issues.vcs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BranchNamingTest {
    @Test
    fun `default pattern`() {
        assertEquals("17-crash-when-opening-settings", BranchNaming.branchName("{number}-{title}", 17, "Crash when opening Settings!"))
    }

    @Test
    fun `slug removes accents and non-latin characters`() {
        assertEquals("cafe-creme-a-la-facon-de-zoe", BranchNaming.slug("Café crème à la façon de Zoë"))
        assertEquals("fix-bug", BranchNaming.slug("修复 fix 🐛 bug"))
        assertEquals("", BranchNaming.slug("日本語"))
    }

    @Test
    fun `slug is cut at a word boundary`() {
        val slug = BranchNaming.slug("one two three four five six seven eight nine ten eleven twelve")
        assertEquals("one-two-three-four-five-six-seven-eight", slug)
        assertEquals(40, BranchNaming.slug("x".repeat(60)).length)
    }

    @Test
    fun `generated names follow git rules`() {
        assertEquals("feature/17-x", BranchNaming.branchName("feature//{number}-{title}", 17, "x"))
        assertEquals("a.b/c", BranchNaming.sanitize("a..b/c.lock"))
        assertEquals("a-b-c", BranchNaming.sanitize("a b~c"))
        assertEquals("x-y", BranchNaming.sanitize("-x@{y."))
        assertEquals("17", BranchNaming.branchName("{number}-{title}", 17, "日本語"))
    }

    @Test
    fun `other patterns, and invalid ones fall back to the default`() {
        assertEquals("issue/17", BranchNaming.branchName("issue/{number}", 17, "Whatever"))
        assertEquals("users/me/17-fix", BranchNaming.branchName("users/me/{number}-{title}", 17, "Fix"))
        assertEquals("17-fix", BranchNaming.branchName("{title}", 17, "Fix"))
        assertEquals(BranchNaming.PatternProblem.NO_NUMBER, BranchNaming.patternProblem("{title}"))
        assertEquals(BranchNaming.PatternProblem.REPEATED_NUMBER, BranchNaming.patternProblem("{number}-{number}"))
    }

    @Test
    fun `issue number is read back from branch names`() {
        assertEquals(17, BranchNaming.issueNumber("{number}-{title}", "17-crash-when-opening-settings"))
        assertEquals(17, BranchNaming.issueNumber("{number}-{title}", "17"))
        assertEquals(17, BranchNaming.issueNumber("issue/{number}", "issue/17"))
        assertEquals(4, BranchNaming.issueNumber("feat/{title}-{number}", "feat/add-v2-api-4"))
        assertEquals(9, BranchNaming.issueNumber("a.b/{number}", "a.b/9"))
        assertNull(BranchNaming.issueNumber("{number}-{title}", "main"))
        assertNull(BranchNaming.issueNumber("issue/{number}", "release-2"))
        assertNull(BranchNaming.issueNumber("a.b/{number}", "axb/9"))
        assertNull(BranchNaming.issueNumber("{title}", "17-x"))
    }

    @Test
    fun `remembered link wins over the branch name`() {
        assertEquals(5, IssueBranches.resolve(5, "{number}-{title}", "17-x"))
        assertEquals(17, IssueBranches.resolve(null, "{number}-{title}", "17-x"))
        assertNull(IssueBranches.resolve(null, "{number}-{title}", "main"))
    }
}
