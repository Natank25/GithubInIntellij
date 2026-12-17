package io.github.natank25

import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.repo.GitHubRepoContext

/**
 * Minimal headless-IDE test: proves the plugin loads and the test fixture works.
 * Use this as the template for new platform tests.
 */
class PluginSmokeTest : BasePlatformTestCase() {

    fun testMessageBundleResolves() {
        assertEquals("GitHub Issues", MyMessageBundle.message("notification.group.issues"))
    }

    fun testProjectFixtureIsAvailable() {
        assertNotNull(project)
        assertFalse(project.isDisposed)
    }

    fun testServicesStartInAProjectWithoutGitHubRemotes() {
        assertNotNull(project.service<GitHubAuthService>())
        assertNotNull(project.service<IssuesRepository>())
        val repoContext = project.service<GitHubRepoContext>()
        assertEmpty(repoContext.repositories.value)
        assertNull(repoContext.selected.value)
    }

    fun testIssueActionsAreRegistered() {
        val manager = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        listOf("GHInPlace.Issue.Create", "GHInPlace.Issue.Close", "GHInPlace.Issue.CloseNotPlanned", "GHInPlace.Issue.Reopen",
            "GHInPlace.Issue.OpenInBrowser", "GHInPlace.Issue.CopyLink", "GHInPlace.Issue.CreateBranch", "GHInPlace.Project.OpenBoard", "GHInPlace.IssueList.Popup",
            "GHInPlace.PullRequest.OpenInBrowser", "GHInPlace.PullRequest.CopyLink", "GHInPlace.PullRequestList.Popup").forEach {
            assertNotNull(it, manager.getAction(it))
        }
    }

    fun testListMenusStartWithOpen() {
        val manager = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        for ((group, open) in listOf("GHInPlace.IssueList.Popup" to "GHInPlace.Issue.Open", "GHInPlace.PullRequestList.Popup" to "GHInPlace.PullRequest.Open")) {
            val children = (manager.getAction(group) as com.intellij.openapi.actionSystem.DefaultActionGroup).getChildActionsOrStubs()
            assertEquals(group, open, manager.getId(children.first()))
        }
    }

    fun testLinkToBranchIsInTheIssueMenus() {
        val manager = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        for (group in listOf("GHInPlace.IssueList.Popup", "EditorTabPopupMenu")) {
            val children = (manager.getAction(group) as com.intellij.openapi.actionSystem.DefaultActionGroup).getChildActionsOrStubs()
            assertTrue(group, children.any { manager.getId(it) == "GHInPlace.Issue.LinkToBranch" })
        }
    }

    fun testNewPullRequestIsInTheGitMenuAndBranchPopup() {
        val manager = com.intellij.openapi.actionSystem.ActionManager.getInstance()
        for (group in listOf("Git.Menu", "Git.Experimental.Branch.Popup.Actions")) {
            val children = (manager.getAction(group) as com.intellij.openapi.actionSystem.DefaultActionGroup).getChildActionsOrStubs()
            assertTrue(group, children.any { manager.getId(it) == "GHInPlace.PullRequest.Create" })
        }
    }
}
