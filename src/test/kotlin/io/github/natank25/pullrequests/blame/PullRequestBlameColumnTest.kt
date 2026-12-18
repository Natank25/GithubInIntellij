package io.github.natank25.pullrequests.blame

import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.openapi.vcs.annotate.LineAnnotationAspect
import com.intellij.openapi.vcs.history.VcsFileRevision
import com.intellij.openapi.vcs.history.VcsRevisionNumber
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.CommitPullRequest
import io.github.natank25.api.model.PullRequestState
import java.awt.Cursor
import java.util.Date

class PullRequestBlameColumnTest : BasePlatformTestCase() {
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    /** Lines' commits, by line; null: not committed. */
    private class FakeAnnotation(project: Project, private val file: VirtualFile?, private val lines: List<String?>) : FileAnnotation(project) {
        override fun getFile() = file
        override fun getAnnotatedContent(): String? = null
        override fun getCurrentRevision(): VcsRevisionNumber? = null
        override fun getAspects(): Array<LineAnnotationAspect> = emptyArray()
        override fun getLineCount() = lines.size
        override fun getToolTip(lineNumber: Int): String? = null
        override fun getLineRevisionNumber(lineNumber: Int): VcsRevisionNumber? = lines.getOrNull(lineNumber)?.let { Rev(it) }
        override fun getLineDate(lineNumber: Int): Date? = null
        override fun getRevisions(): List<VcsFileRevision>? = null
    }

    private class Rev(val hash: String) : VcsRevisionNumber {
        override fun asString() = hash
        override fun compareTo(other: VcsRevisionNumber?) = hash.compareTo(other?.asString().orEmpty())
    }

    fun testLinesShowTheirPullRequest() {
        val annotation = FakeAnnotation(project, null, listOf("a", "b", null))
        val column = PullRequestBlameColumn(project, annotation, repo)
        column.pullRequests = mapOf("a" to CommitPullRequest(12, "Add <dark> theme", PullRequestState.MERGED))
        assertEquals(listOf("#12", "", ""), (0..2).map(column::getValue))
        assertEquals("<html>Pull request #12 Add &lt;dark&gt; theme (merged). Click to open it.</html>", column.getTooltipText(0))
        assertNull(column.getTooltipText(1))
        assertEquals(Cursor.HAND_CURSOR, column.getCursor(0).type)
        assertEquals(Cursor.DEFAULT_CURSOR, column.getCursor(1).type)
        assertEquals("Pull Request", column.displayName)
        assertTrue(column.isShowByDefault)
    }

    fun testNoColumnOutsideAGitHubRepository() {
        val file = myFixture.configureByText("a.txt", "x").virtualFile
        assertNull(PullRequestBlameColumnProvider().createColumn(FakeAnnotation(project, file, listOf("a"))))
    }
}
