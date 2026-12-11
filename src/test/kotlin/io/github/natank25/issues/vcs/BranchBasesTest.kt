package io.github.natank25.issues.vcs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class BranchBasesTest {
    @Test
    fun `git log lines are parsed and bad ones skipped`() {
        val hash = "0123456789abcdef0123456789abcdef01234567"
        val commits = BranchBases.parseLog(listOf(
            "$hash\u001fMona Lisa\u001f1765440000\u001fFix: a\u001fb",
            "garbage",
            "$hash\u001fx\u001fnot-a-date\u001fs",
        ))
        assertEquals(listOf(RecentCommit(hash, "Fix: a\u001fb", "Mona Lisa", Instant.ofEpochSecond(1765440000))), commits)
        assertEquals("01234567", commits.single().shortHash)
        assertEquals(listOf("--all", "--max-count=5", "--date-order", "--format=%H%x1f%an%x1f%at%x1f%s"), BranchBases.logArgs(5))
    }

    @Test
    fun `branch choices list local branches first and drop remote HEAD`() {
        assertEquals(
            listOf(BranchBase.Branch("a", false), BranchBase.Branch("main", false), BranchBase.Branch("origin/b", true), BranchBase.Branch("upstream/a", true)),
            BranchBases.branchChoices(listOf("main", "a"), listOf("upstream/a", "origin/HEAD", "origin/b")),
        )
    }

    @Test
    fun `the usual default branch is preferred, local before remote`() {
        assertEquals(BranchBase.Branch("main", false), BranchBases.preferredBranch(listOf("feature", "main"), listOf("origin/main")))
        assertEquals(BranchBase.Branch("origin/main", true), BranchBases.preferredBranch(listOf("feature"), listOf("origin/x", "origin/main")))
        assertEquals(BranchBase.Branch("master", false), BranchBases.preferredBranch(listOf("master"), listOf("origin/develop")))
        assertEquals(BranchBase.Branch("feature", false), BranchBases.preferredBranch(listOf("feature"), listOf("origin/x")))
        assertEquals(BranchBase.Branch("origin/x", true), BranchBases.preferredBranch(emptyList(), listOf("origin/x")))
        assertNull(BranchBases.preferredBranch(emptyList(), emptyList()))
    }
}
