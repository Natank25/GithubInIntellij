package io.github.natank25.actions.graphs

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.components.JBScrollPane
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import java.awt.Point
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.time.Instant

class JobGraphCanvasTest : BasePlatformTestCase() {
    private fun at(time: String): Instant = Instant.parse("2026-12-30T$time")

    private val file = listOf(
        FileJob("build", "Build", emptyList(), false, null),
        FileJob("test", "Test", listOf("build"), true, null),
        FileJob("deploy", "Deploy", listOf("test"), false, null),
    )
    private val jobs = listOf(
        WorkflowJob(1, "Build", RunState.SUCCESS, at("10:00:00Z"), at("10:01:00Z"), "", emptyList()),
        WorkflowJob(2, "Test (ubuntu)", RunState.SUCCESS, at("10:01:05Z"), at("10:04:00Z"), "", emptyList()),
        WorkflowJob(3, "Test (windows)", RunState.FAILURE, at("10:01:05Z"), at("10:06:00Z"), "", emptyList()),
        WorkflowJob(4, "Deploy", RunState.IN_PROGRESS, at("10:06:10Z"), null, "", emptyList()),
    )

    private val selected = mutableListOf<Long?>()
    private val opened = mutableListOf<Long>()

    /** At 100 %, so model points are pixels (times the IDE's scale, 1 in tests). */
    private fun canvas() = JobGraphCanvas(onSelect = { selected += it?.id }, onOpen = { opened += it.id }, clock = { at("10:07:00Z") }).apply {
        show(JobGraph.of(file, jobs), newRun = true)
        size = preferredSize
    }

    private fun mouse(canvas: JobGraphCanvas, id: Int, point: Point, clicks: Int = 1) =
        canvas.dispatchEvent(MouseEvent(canvas, id, 0, 0, point.x, point.y, clicks, false, MouseEvent.BUTTON1))

    private fun click(canvas: JobGraphCanvas, point: Point, clicks: Int = 1) {
        mouse(canvas, MouseEvent.MOUSE_PRESSED, point, clicks)
        mouse(canvas, MouseEvent.MOUSE_CLICKED, point, clicks)
    }

    private fun centre(canvas: JobGraphCanvas, key: String) = canvas.layout.boxes.getValue(key).let { Point(it.x + 40, it.y + 20) }

    fun testPaintsAndClickSelectsAndDoubleClickOpens() {
        val canvas = canvas()
        canvas.selectedJobId = 1
        val image = BufferedImage(canvas.width, canvas.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            canvas.paint(g)
        } finally {
            g.dispose()
        }
        click(canvas, centre(canvas, "deploy"))
        assertEquals(listOf<Long?>(4), selected)
        click(canvas, centre(canvas, "build"), clicks = 2)
        assertEquals(listOf(1L), opened)
        click(canvas, Point(2, 2))
        assertEquals("the background clears the selection", null, selected.last())
    }

    fun testAGroupExpandsToItsLegsWhichCanBeSelected() {
        val canvas = canvas()
        val test = canvas.layout.boxes.getValue("test")
        click(canvas, Point(test.x + test.width - 10, test.y + 15))
        val expanded = canvas.layout.boxes.getValue("test")
        assertEquals(listOf(2L, 3L), expanded.legs)
        val windows = Point(expanded.x + 40, expanded.y + JobGraphLayout.NODE_HEIGHT + JobGraphLayout.LEG_HEIGHT + 10)
        click(canvas, windows)
        assertEquals(3L, selected.last())
        click(canvas, windows, clicks = 2)
        assertEquals("a leg opens itself", listOf(3L), opened)
        canvas.show(JobGraph.of(file, jobs), newRun = false)
        assertEquals("kept while the same run shows", 2, canvas.layout.boxes.getValue("test").legs.size)
        canvas.show(JobGraph.of(file, jobs), newRun = true)
        assertEquals("a new run starts collapsed", 0, canvas.layout.boxes.getValue("test").legs.size)
    }

    fun testTooltipsSayTheNeedsAndTheCriticalPath() {
        val finished = jobs.dropLast(1) + WorkflowJob(4, "Deploy", RunState.SUCCESS, at("10:06:10Z"), at("10:06:40Z"), "", emptyList())
        val canvas = canvas().apply { show(JobGraph.of(file, finished), newRun = false) }
        val tip = canvas.getToolTipText(MouseEvent(canvas, MouseEvent.MOUSE_MOVED, 0, 0, centre(canvas, "test").x, centre(canvas, "test").y, 0, false))!!
        assertTrue(tip, tip.contains("1 of 2 passed"))
        assertTrue(tip, tip.contains("Needs Build"))
        assertTrue(tip, tip.contains("critical path"))
    }

    fun testASkippedJobSaysSoRatherThanItsZeroTime() {
        val skipped = jobs.dropLast(1) + WorkflowJob(4, "Deploy", RunState.SKIPPED, at("10:06:10Z"), at("10:06:10Z"), "", emptyList())
        val canvas = canvas().apply { show(JobGraph.of(file, skipped), newRun = false) }
        assertEquals("Skipped", canvas.detail(canvas.graph!!.nodes.getValue("deploy")))
        assertEquals("1m", canvas.detail(canvas.graph!!.nodes.getValue("build")))
    }

    fun testCtrlWheelZoomsAndFitShowsTheWholeGraph() {
        val canvas = canvas()
        // The graph is 744 px wide at 100 %: a 400 px view fits it at about 54 %.
        val scroll = JBScrollPane(canvas).apply { setSize(400, 300) }
        scroll.doLayout()
        scroll.viewport.setSize(400, 300)
        val fit = canvas.fitZoom()
        assertTrue("$fit", fit < 1.0)
        canvas.setZoom(fit)
        assertTrue("${canvas.preferredSize}", canvas.preferredSize.width <= 400 + 1)
        scroll.viewport.setSize(100, 300)
        assertEquals("never below the smallest zoom", 0.3, canvas.fitZoom(), 0.0)
        canvas.setZoom(100.0)
        assertEquals("capped", 2.0, canvas.zoom)
    }
}
