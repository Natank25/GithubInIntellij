package io.github.natank25.issues.vcs

import com.intellij.openapi.vcs.IssueNavigationLink
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueReferencesTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")

    @Test
    fun `reference before the caret`() {
        assertEquals("#", IssueReferences.prefixAt("Fix #", 5))
        assertEquals("#12", IssueReferences.prefixAt("Fix #12", 7))
        assertEquals("#cras", IssueReferences.prefixAt("Fix #cras and more", 9))
        assertNull(IssueReferences.prefixAt("Fix #12 ", 8))
        assertNull(IssueReferences.prefixAt("abc#12", 6))
        assertNull(IssueReferences.prefixAt("## heading", 2))
    }

    @Test
    fun `closes message leaves the subject line empty`() {
        assertEquals("\n\nCloses #17", IssueReferences.closesMessage(17))
    }

    @Test
    fun `navigation link matches issue references only`() {
        val link = IssueReferences.navigationLink(repo)
        assertEquals("https://github.com/octo/hello/issues/$1", link.linkRegexp)
        val pattern = link.issuePattern
        assertEquals("12", pattern.matcher("Fixes #12.").also { assertTrue(it.find()) }.group(1))
        assertFalse(pattern.matcher("see abc#12 and owner/repo#3 and ##4").find())
    }

    @Test
    fun `existing link for the repository is detected`() {
        assertTrue(IssueReferences.hasNavigationLink(listOf(IssueReferences.navigationLink(repo)), repo))
        assertFalse(IssueReferences.hasNavigationLink(listOf(IssueNavigationLink("[A-Z]+-\\d+", "https://jira.example.com/browse/$0")), repo))
    }

    @Test
    fun `issue matcher matches number prefixes and title words`() {
        val number = IssuePrefixMatcher("#1")
        assertTrue(number.prefixMatches("#17"))
        assertFalse(number.prefixMatches("#27"))
        val word = IssuePrefixMatcher("#settings")
        assertTrue(word.prefixMatches("#Crash when opening Settings"))
        assertFalse(word.prefixMatches("#17"))
        assertTrue(IssuePrefixMatcher("#").prefixMatches("#anything"))
    }
}
