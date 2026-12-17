package io.github.natank25.issues.vcs

import com.intellij.openapi.components.service
import com.intellij.openapi.vcs.changes.ChangeListManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import io.github.natank25.settings.GitHubIssuesConfigurable
import io.github.natank25.settings.GitHubIssuesSettings
import java.util.ResourceBundle

class IssueVcsPlatformTest : BasePlatformTestCase() {
    fun testDefaultsAndNoCurrentIssueWithoutRepository() {
        val settings = service<GitHubIssuesSettings>()
        assertEquals(BranchNaming.DEFAULT_PATTERN, settings.branchNamePattern)
        assertTrue(settings.state.addClosesLine)
        assertNull(project.service<IssueBranches>().currentIssue.value)
        val changeList = ChangeListManager.getInstance(project).defaultChangeList
        assertNull(ClosesIssueCommitMessageProvider().getCommitMessage(changeList, project))
    }

    fun testRememberedBranchIsPersisted() {
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val branches = IssueBranches(project, scope)
            val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "o", "r")
            val before = branches.state.modificationCount
            branches.remember(repo, "17-something", 5)
            assertTrue(branches.state.modificationCount > before)
            assertEquals(5, branches.issueFor(repo, "17-something"))
            assertEquals(17, branches.issueFor(repo, "17-other"))
            branches.forget(repo, "17-something")
            assertNull(branches.issueFor(repo, "17-something"))
            branches.remember(repo, "17-something", 8)
            assertEquals(8, branches.issueFor(repo, "17-something"))
        } finally {
            scope.cancel()
        }
    }

    fun testSettingsPageBuilds() {
        val configurable = GitHubIssuesConfigurable()
        try {
            assertNotNull(configurable.createComponent())
            assertFalse(configurable.isModified)
            assertEquals(MyMessageBundle.message("settings.issues.branch.pattern.preview", "bug/17-crash-when-opening-settings"),
                GitHubIssuesConfigurable.previewText("{label}/{number}-{title}"))
        } finally {
            configurable.disposeUIResources()
        }
    }

    /** Every message must format; a stray `{word}` or apostrophe would break MessageFormat or vanish. */
    fun testAllMessagesFormat() {
        val bundle = ResourceBundle.getBundle("messages.MyMessageBundle")
        for (key in bundle.keySet()) {
            // Plural (`choice`) parameters need numbers; numbers also fill plain `{0}` parameters.
            val args: Array<Any> = if (",choice," in bundle.getString(key)) arrayOf(1, 1, 1, 1, 1, 1) else arrayOf("A", "B", "C", "D", 1, "F")
            val text = MyMessageBundle.message(key, *args)
            assertFalse(key, text.contains("{") && Regex("""\{\d""").containsMatchIn(text))
            if (bundle.getString(key).contains('\'')) assertTrue("apostrophe lost in $key", text.contains('\''))
        }
        assertTrue(MyMessageBundle.message("error.not.found").contains("can't"))
        assertTrue(MyMessageBundle.message("settings.issues.branch.pattern.no.number", "{number}").contains("{number}"))
    }
}
