package io.github.natank25.issues.vcs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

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
    fun `other patterns, and unusable ones fall back to the default`() {
        assertEquals("issue/17", BranchNaming.branchName("issue/{number}", 17, "Whatever"))
        assertEquals("users/me/17-fix", BranchNaming.branchName("users/me/{number}-{title}", 17, "Fix"))
        assertEquals("fix", BranchNaming.branchName("{title}", 17, "Fix"))
        assertEquals("17-17", BranchNaming.branchName("{number}-{number}", 17, "Fix"))
        assertEquals("17-fix", BranchNaming.branchName("{titel}", 17, "Fix"))
        assertEquals("17-fix", BranchNaming.branchName("  ", 17, "Fix"))
        assertEquals(listOf("{titel}"), BranchNaming.unknownPlaceholders("{number}-{titel}"))
        assertTrue(BranchNaming.isUsable("{title}"))
        assertFalse(BranchNaming.canReadBack("{title}"))
    }

    @Test
    fun `every placeholder`() {
        val values = BranchNameValues(
            number = 17, title = "Crash!", type = "Bug Report", labels = listOf("Good First Issue", "bug"), milestone = "v1.2 (Spring)",
            author = "Octo_Cat", assignee = "hubot", owner = "Octo-Org", repo = "Hello.World", date = LocalDate.of(2026, 12, 11),
        )
        assertEquals("bug-report/good-first-issue/v1-2-spring/octo-cat/hubot/octo-org/hello-world/2026-12-11/17-crash",
            BranchNaming.branchName("{type}/{label}/{milestone}/{author}/{assignee}/{owner}/{repo}/{date}/{number}-{title}", values))
    }

    @Test
    fun `placeholders without a value are left out with their separator`() {
        val values = BranchNameValues(number = 17, title = "Fix it")
        assertEquals("17-fix-it", BranchNaming.branchName("{label}/{number}-{title}", values))
        assertEquals("feat/17", BranchNaming.branchName("feat/{milestone}/{number}", values))
        assertEquals("17-fix-it", BranchNaming.branchName("{number}-{assignee}-{title}", values))
        assertEquals("17", BranchNaming.branchName("{label}", values))
        assertEquals("17-fix-it", BranchNaming.branchName("{type}/{number}-{title}", values))
        assertEquals(17, BranchNaming.issueNumber("{type}/{number}-{title}", "17-fix-it"))
        assertEquals(17, BranchNaming.issueNumber("{type}/{number}-{title}", "feature/17-fix-it"))
        assertTrue(BranchNaming.needsType("{type}/{number}"))
        assertFalse(BranchNaming.needsType("{number}-{title}"))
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
        assertNull(BranchNaming.issueNumber("{titel}-{number}", "x-17"))
    }

    @Test
    fun `issue number is read back when other placeholders were empty`() {
        val pattern = "{label}/{milestone}/{number}-{assignee}-{title}"
        assertEquals(17, BranchNaming.issueNumber(pattern, "bug/v1/17-hubot-fix-it"))
        assertEquals(17, BranchNaming.issueNumber(pattern, "17-fix-it"))
        assertEquals(17, BranchNaming.issueNumber(pattern, "bug/17"))
        assertEquals(17, BranchNaming.issueNumber("feat/{milestone}/{number}", "feat/17"))
        assertNull(BranchNaming.issueNumber("feat/{milestone}/{number}", "fix/17"))
        assertEquals(17, BranchNaming.issueNumber("{number}/{title}-{number}", "17/fix-17"))
        assertNull(BranchNaming.issueNumber("{number}/{title}-{number}", "17/fix-18"))
        for (number in listOf(3, 42)) {
            for (values in listOf(BranchNameValues(number, "Fix it", labels = listOf("bug"), milestone = "v2", assignee = "me"), BranchNameValues(number, "日本語"))) {
                assertEquals(number, BranchNaming.issueNumber(pattern, BranchNaming.branchName(pattern, values)))
            }
        }
    }

    @Test
    fun `remembered link wins over the branch name`() {
        assertEquals(5, IssueBranches.resolve(5, "{number}-{title}", "17-x"))
        assertEquals(17, IssueBranches.resolve(null, "{number}-{title}", "17-x"))
        assertNull(IssueBranches.resolve(null, "{number}-{title}", "main"))
        assertNull("unlinked: the name no longer counts", IssueBranches.resolve(IssueBranches.NO_ISSUE, "{number}-{title}", "17-x"))
    }
}
