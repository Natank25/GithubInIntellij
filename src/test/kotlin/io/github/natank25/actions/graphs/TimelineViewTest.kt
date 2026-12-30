package io.github.natank25.actions.graphs

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.JBUI
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.time.Instant

class TimelineViewTest : BasePlatformTestCase() {
    private fun at(time: String): Instant = Instant.parse("2026-12-30T$time")

    private fun workflowRun(id: Long = 1, state: RunState = RunState.FAILURE) =
        WorkflowRun(id, "Build", "Merge", 1, 1, "push", state, "main", "sha", "", null, at("15:54:26Z"), at("16:00:32Z"), at("15:54:26Z"))

    private val steps = listOf(
        WorkflowStep(1, "Set up job", RunState.SUCCESS, at("15:54:34Z"), at("15:54:40Z")),
        WorkflowStep(2, "Run tests", RunState.FAILURE, at("15:54:40Z"), at("15:57:30Z")),
    )
    private val jobs = listOf(
        WorkflowJob(1, "Test", RunState.FAILURE, at("15:54:34Z"), at("15:57:34Z"), "", steps, at("15:54:27Z")),
        WorkflowJob(2, "Build", RunState.SUCCESS, at("15:54:34Z"), at("15:57:37Z"), "", steps.take(1), at("15:54:27Z")),
    )

    private val selected = mutableListOf<Long?>()
    private val opened = mutableListOf<Long>()

    private fun view() = TimelineView(onSelect = { selected += it?.id }, onOpen = { opened += it.id }, clock = { at("17:00:00Z") })
        .apply { setSize(800, 300) }

    private fun paint(view: TimelineView) {
        val image = BufferedImage(view.width, view.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            view.paint(g)
        } finally {
            g.dispose()
        }
    }

    private fun press(view: TimelineView, x: Int, y: Int, clicks: Int = 1) {
        for (id in listOf(MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_CLICKED)) {
            view.dispatchEvent(MouseEvent(view, id, 0, 0, x, y, clicks, false, MouseEvent.BUTTON1))
        }
    }

    /** The middle of line [index]: lines start under a 24 px header and are 22 px high. */
    private fun yOf(index: Int): Int = JBUI.scale(24) + index * JBUI.scale(22) + JBUI.scale(11)

    fun testFailedJobsStartExpandedAndPaint() {
        val view = view()
        view.show(workflowRun(), jobs)
        assertEquals("Test (failed) with its two steps, then Build",
            listOf("Job:Test", "Step:Set up job", "Step:Run tests", "Job:Build"),
            view.lines.map { line ->
                when (line) {
                    is TimelineView.Line.Job -> "Job:${line.job.job.name}"
                    is TimelineView.Line.Step -> "Step:${line.job.steps[line.index].step.name}"
                }
            })
        view.selectedJobId = 1
        view.highlighted = setOf(1)
        paint(view)
        assertTrue("the end is right of the start", view.xOf(view.timeline!!.length) > view.xOf(java.time.Duration.ZERO))
    }

    fun testAnArrowClickExpandsAndANameClickSelects() {
        val view = view()
        view.show(workflowRun(), jobs)
        val buildY = yOf(3)
        press(view, 4, buildY)
        assertEquals("the arrow expands Build", 5, view.lines.size)
        assertEquals(listOf<Long?>(2), selected)
        press(view, 200, yOf(1))
        assertEquals("a step selects its job", listOf<Long?>(2, 1), selected)
        press(view, 200, yOf(0), clicks = 2)
        assertEquals(listOf(1L), opened)
    }

    fun testKeysMoveBetweenJobsAndOpen() {
        val view = view()
        view.show(workflowRun(), jobs)
        view.selectedJobId = 1
        // Headless, a dispatched key event goes to the focus owner (none): call the view's listener.
        fun key(code: Int) = view.keyListeners.forEach { it.keyPressed(KeyEvent(view, KeyEvent.KEY_PRESSED, 0, 0, code, KeyEvent.CHAR_UNDEFINED)) }
        key(KeyEvent.VK_DOWN)
        assertEquals(listOf<Long?>(2), selected)
        key(KeyEvent.VK_LEFT)
        assertEquals("collapses Test", 2, view.lines.size)
        key(KeyEvent.VK_ENTER)
        assertEquals(listOf(1L), opened)
    }

    fun testTooltipsSayTheWaitAndTheWork() {
        val view = view()
        view.show(workflowRun(), jobs)
        val tip = view.getToolTipText(MouseEvent(view, MouseEvent.MOUSE_MOVED, 0, 0, 300, yOf(0), 0, false))!!
        assertTrue(tip, tip.contains("Waited for a runner 7s"))
        assertTrue(tip, tip.contains("Ran for 3m"))
        val stepTip = view.getToolTipText(MouseEvent(view, MouseEvent.MOUSE_MOVED, 0, 0, 300, yOf(2), 0, false))!!
        assertTrue(stepTip, stepTip.contains("slowest step"))
    }

    fun testANewRunForgetsTheExpansionAndNothingToShowSaysSo() {
        val view = view()
        view.show(workflowRun(), jobs)
        view.toggle(1)
        view.show(workflowRun(id = 2), jobs)
        assertEquals("a new run expands its failed job again", 4, view.lines.size)
        view.show(workflowRun(id = 3), emptyList())
        assertNull(view.timeline)
        assertEquals("No job has started yet", view.emptyText.text)
        view.show(null, null)
        assertEquals("Select a run to see its jobs", view.emptyText.text)
    }
}
