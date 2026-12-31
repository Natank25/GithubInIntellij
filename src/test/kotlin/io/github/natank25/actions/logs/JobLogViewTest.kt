package io.github.natank25.actions.logs

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowStep
import java.time.Instant

class JobLogViewTest : BasePlatformTestCase() {
    private val t = Instant.parse("2026-12-30T10:00:00Z")
    private fun step(n: Int, state: RunState) = WorkflowStep(n, "Step $n", state, t.plusSeconds(n * 10L), t.plusSeconds(n * 10L + 5))

    private val log = JobLogText(
        text = listOf("Step 1   5s", "one", "Step 2   5s", "Group", "inside", "Error: broken", "Step 3", "Step 4   5s", "four").joinToString("\n"),
        steps = listOf(
            StepSection(step(1, RunState.SUCCESS), 0, 6, 1), StepSection(step(2, RunState.FAILURE), 2, 6, 5),
            StepSection(step(3, RunState.SKIPPED), 6, 6, 6), StepSection(step(4, RunState.SUCCESS), 7, 6, 8),
        ),
        groups = listOf(LineRange(3, 4)),
        errors = listOf(5),
    )

    fun testStepsFoldedButTheFailedOneAndGroupsFolded() {
        val view = JobLogView(project, testRootDisposable)
        view.show(log)
        assertEquals(log.text, view.text)
        assertEquals("a fold per step with lines, then the group", listOf(0 to false, 2 to true, 3 to false, 7 to false), view.folds().sortedBy { it.first })
        view.reveal(4)
        assertTrue(view.folds().first { it.first == 7 }.second)
        view.showMessage("Select a job")
        assertNull(view.shown)
    }
}
