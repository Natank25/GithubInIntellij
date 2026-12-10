package io.github.natank25.issues.list

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.MyMessageBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

class IssueListPanelTest : BasePlatformTestCase() {
    fun testShowsNoRepositoryStateInAProjectWithoutGitHubRemotes() {
        val scope = CoroutineScope(SupervisorJob())
        try {
            val panel = IssueListPanel(project, scope)
            val expected = MyMessageBundle.message("issue.list.no.repository")
            val deadline = System.currentTimeMillis() + 5_000
            while (panel.list.emptyText.text != expected && System.currentTimeMillis() < deadline) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(10)
            }
            assertEquals(expected, panel.list.emptyText.text)
            assertEquals(0, panel.list.model.size)
        } finally {
            scope.cancel()
        }
    }

    fun testToolWindowStripeTitleResolves() {
        assertEquals("GitHub Issues", MyMessageBundle.message("toolwindow.stripe.GitHub_Issues"))
    }
}
