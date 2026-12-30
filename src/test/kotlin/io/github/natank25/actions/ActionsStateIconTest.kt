package io.github.natank25.actions

import com.intellij.icons.AllIcons
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.model.RunState

class ActionsStateIconTest : BasePlatformTestCase() {
    fun testFailuresAreRedAndSkippedOnesGray() {
        // TestFailed and TestSkipped are both yellow in the new UI; TestError is red, TestIgnored gray in both UIs.
        assertSame(AllIcons.RunConfigurations.TestError, ActionsPanel.stateIcon(RunState.FAILURE))
        assertSame(AllIcons.RunConfigurations.TestIgnored, ActionsPanel.stateIcon(RunState.SKIPPED))
    }

    fun testEveryFinishedStateHasItsOwnIcon() {
        val finished = RunState.entries.filter { it.finished }
        assertEquals(finished.size, finished.map(ActionsPanel::stateIcon).toSet().size)
    }
}
