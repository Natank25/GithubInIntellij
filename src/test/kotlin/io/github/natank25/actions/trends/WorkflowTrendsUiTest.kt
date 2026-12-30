package io.github.natank25.actions.trends

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ui.JBUI
import io.github.natank25.actions.ActionsNavigator
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import java.awt.event.MouseEvent
import java.awt.image.BufferedImage
import java.time.Instant
import javax.swing.JComponent

class WorkflowTrendsUiTest : BasePlatformTestCase() {
    // An unreachable host: no token is found for it, so nothing goes to the network.
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    private fun at(minute: Long): Instant = Instant.parse("2026-12-30T10:00:00Z").plusSeconds(minute * 60)

    private fun run(id: Long, state: RunState = RunState.SUCCESS) =
        WorkflowRun(id, "Build", "Run $id", id.toInt(), 1, "push", state, "main", "sha$id", "", null, at(id * 10), at(id * 10 + 5), at(id * 10))

    private val runs = listOf(run(1), run(2, RunState.FAILURE), run(3, RunState.CANCELLED), run(4))
    private val jobs = runs.associate { r ->
        r.id to listOf(
            WorkflowJob(r.id * 10, "build", RunState.SUCCESS, at(r.id * 10), at(r.id * 10 + 2), "", emptyList(), at(r.id * 10)),
            WorkflowJob(r.id * 10 + 1, "test (a)", if (r.state == RunState.FAILURE) RunState.FAILURE else RunState.SUCCESS,
                at(r.id * 10 + 2), at(r.id * 10 + 2 + r.id), "", emptyList(), at(r.id * 10 + 2)),
        )
    }
    private val series = TrendSeries.of(runs, jobs)

    private fun paint(component: JComponent) {
        val image = BufferedImage(component.width, component.height, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            component.paint(g)
        } finally {
            g.dispose()
        }
    }

    private fun press(component: JComponent, x: Int, y: Int) =
        component.dispatchEvent(MouseEvent(component, MouseEvent.MOUSE_PRESSED, 0, 0, x, y, 1, false, MouseEvent.BUTTON1))

    fun testOneTabPerWorkflowAndTheProviderCreatesThePanel() {
        val files = project.service<WorkflowTrendsFiles>()
        val file = files.get(repo, 7, "Build")
        assertSame(file, files.get(repo, 7, "Build"))
        assertNotSame(file, files.get(repo, 8, "Release"))
        assertEquals("Trends: Build", file.name)
        val provider = WorkflowTrendsEditorProvider()
        assertTrue(provider.accept(project, file))
        assertFalse(provider.accept(project, myFixture.configureByText("a.txt", "").virtualFile))
        assertEquals(FileEditorPolicy.HIDE_DEFAULT_EDITOR, provider.policy)
        val editor = provider.createEditor(project, file)
        try {
            assertInstanceOf(editor.component, WorkflowTrendsPanel::class.java)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testARunToShowWaitsForItsRepositoryAndIsTakenOnce() {
        val navigator = ActionsNavigator(project)
        val other = RepoCoordinates(repo.server, "octo", "other")
        navigator.showRun(repo, runs[1])
        assertNull("another repository's window doesn't take it", navigator.take(other))
        assertEquals(runs[1], navigator.take(repo))
        assertNull(navigator.take(repo))
    }

    fun testTheChartPaintsSelectsRunsAndTellsTheirTimes() {
        val selected = mutableListOf<Long>()
        val chart = TrendChart { selected += it.id }
        chart.show(series)
        chart.jobs = series.jobKeys
        chart.selectedRunId = 2
        chart.setSize(600, chart.preferredSize.height)
        paint(chart)
        val y = JBUI.scale(60)
        press(chart, chart.xOf(3), y)
        assertEquals("the newest run is right-most", listOf(4L), selected)
        press(chart, (chart.xOf(0) + chart.xOf(1)) / 2 + 1, y)
        assertEquals("between two runs: the nearer", listOf(4L, 2L), selected)
        val tip = chart.getToolTipText(MouseEvent(chart, MouseEvent.MOUSE_MOVED, 0, 0, chart.xOf(1), y, 0, false))!!
        assertTrue(tip, tip.contains("Build #2"))
        assertTrue("20 to 24 min", tip.contains("Took 4m"))
        assertTrue(tip, tip.contains("test: 2m"))
        assertNull("far from any run", TrendChart {}.apply { setSize(600, 400) }.pointAt(10))
    }

    fun testTheStripShowsEachJobPerRunAndSelectsRuns() {
        val selected = mutableListOf<Long>()
        val strip = ReliabilityStrip { selected += it.id }
        strip.show(JobReliability.of(series))
        strip.selectedRunId = 1
        strip.size = strip.preferredSize
        paint(strip)
        assertEquals(RunState.FAILURE, strip.stateOf("test", 2))
        val test = strip.histories.indexOfFirst { it.key == "test" }
        val rowY = JBUI.scale(26) + test * JBUI.scale(22) + JBUI.scale(11)
        val square = JBUI.scale(310) + 3 * JBUI.scale(15) + JBUI.scale(5)
        press(strip, square, rowY)
        assertEquals(listOf(4L), selected)
        val tip = strip.getToolTipText(MouseEvent(strip, MouseEvent.MOUSE_MOVED, 0, 0, JBUI.scale(310) + JBUI.scale(15) + 3, rowY, 0, false))!!
        assertTrue(tip, tip.contains("Failed"))
        assertNull("the names' column", strip.resultAt(10, rowY))
    }
}
