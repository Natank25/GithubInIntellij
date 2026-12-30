package io.github.natank25.actions.graphs

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class RunTimelineTest {
    private fun at(time: String): Instant = Instant.parse("2026-12-30T$time")
    private fun s(seconds: Long): Duration = Duration.ofSeconds(seconds)

    private fun run(state: RunState = RunState.SUCCESS, started: String? = "15:54:26Z") = WorkflowRun(
        1, "Build", "Merge", 1, 1, "push", state, "main", "sha", "", null, at("15:54:26Z"), at("16:00:32Z"), started?.let(::at),
    )

    private fun job(
        id: Long, name: String, created: String?, started: String?, completed: String?,
        state: RunState = RunState.SUCCESS, steps: List<WorkflowStep> = emptyList(),
    ) = WorkflowJob(id, name, state, started?.let(::at), completed?.let(::at), "", steps, created?.let(::at))

    /** This repository's run 52785600960 (Build on main): "Release draft" needs the three others. */
    private val buildRun = listOf(
        job(1, "Verify plugin", "15:54:27Z", "15:54:34Z", "15:59:14Z"),
        job(2, "Build", "15:54:27Z", "15:54:34Z", "15:57:37Z"),
        job(3, "Test", "15:54:27Z", "15:54:33Z", "15:57:34Z"),
        job(4, "Release draft", "15:59:14Z", "15:59:21Z", "16:00:32Z"),
    )

    @Test
    fun `jobs in start order, each waiting for a runner then running, from the attempt's start`() {
        val timeline = RunTimeline.of(run(), buildRun, at("17:00:00Z"))!!
        assertEquals(at("15:54:26Z"), timeline.start)
        assertEquals(listOf("Test", "Verify plugin", "Build", "Release draft"), timeline.rows.map { it.job.name })
        val release = timeline.rows.last()
        assertEquals("waits from when its needs finished", Span(s(288), s(295)), release.queued)
        assertEquals(Span(s(295), s(366)), release.running)
        assertEquals(s(366), timeline.length)
        assertNull("finished: no now line", timeline.now)
    }

    @Test
    fun `an unfinished run grows to now`() {
        val jobs = listOf(
            job(1, "Build", "15:54:27Z", "15:54:34Z", null, RunState.IN_PROGRESS, listOf(
                WorkflowStep(1, "Set up", RunState.SUCCESS, at("15:54:34Z"), at("15:54:40Z")),
                WorkflowStep(2, "Compile", RunState.IN_PROGRESS, at("15:54:40Z"), null),
                WorkflowStep(3, "Upload", RunState.QUEUED, null, null),
            )),
            job(2, "Release", "15:54:27Z", null, null, RunState.QUEUED),
        )
        val timeline = RunTimeline.of(run(RunState.IN_PROGRESS), jobs, at("15:56:26Z"))!!
        assertEquals(s(120), timeline.now)
        assertEquals(s(120), timeline.length)
        val build = timeline.rows.first()
        assertEquals(Span(s(8), s(120), ongoing = true), build.running)
        assertEquals(Span(s(14), s(120), ongoing = true), build.steps[1].span)
        assertNull("not reached", build.steps[2].span)
        assertEquals(1, build.slowestStep)
        val release = timeline.rows.last()
        assertEquals("not started: last, still waiting", "Release", release.job.name)
        assertEquals(Span(s(1), s(120), ongoing = true), release.queued)
        assertNull(release.running)
    }

    @Test
    fun `skipped jobs and steps without times have no bars`() {
        val jobs = listOf(
            job(1, "Build", "15:54:27Z", "15:54:34Z", "15:55:00Z", steps = listOf(
                WorkflowStep(1, "Lint", RunState.SKIPPED, null, null),
                WorkflowStep(2, "Compile", RunState.SUCCESS, at("15:54:34Z"), at("15:55:00Z")),
            )),
            job(2, "Deploy", null, "15:55:00Z", "15:55:00Z", RunState.SKIPPED),
        )
        val timeline = RunTimeline.of(run(), jobs, at("17:00:00Z"))!!
        val build = timeline.rows.first()
        assertNull(build.steps[0].span)
        assertEquals(1, build.slowestStep)
        val deploy = timeline.rows.last()
        assertNull(deploy.queued)
        assertEquals("a zero-length marker", Duration.ZERO, deploy.running?.length)
    }

    @Test
    fun `a re-run of failed jobs keeps earlier jobs, which move the start back`() {
        val jobs = listOf(
            job(1, "Build", "15:00:00Z", "15:00:05Z", "15:03:00Z"),
            job(2, "Test", "15:54:27Z", "15:54:34Z", "15:57:37Z"),
        )
        val timeline = RunTimeline.of(run(started = "15:54:26Z"), jobs, at("17:00:00Z"))!!
        assertEquals(at("15:00:00Z"), timeline.start)
        assertEquals(Span(s(0), s(5)), timeline.rows.first().queued)
    }

    @Test
    fun `nothing to place`() {
        assertNull(RunTimeline.of(null, emptyList(), at("17:00:00Z")))
        assertNull(RunTimeline.of(null, listOf(job(1, "Build", null, null, null, RunState.QUEUED)), at("17:00:00Z")))
        assertNull("a run's start alone isn't enough", RunTimeline.of(run(RunState.IN_PROGRESS), emptyList(), at("17:00:00Z")))
    }

    @Test
    fun `a clock running behind gives no negative parts`() {
        val timeline = RunTimeline.of(null, listOf(job(1, "Build", "15:54:40Z", "15:54:34Z", "15:55:00Z")), at("17:00:00Z"))!!
        assertNull("created after it started", timeline.rows.single().queued)
        assertTrue(timeline.rows.single().running!!.length >= Duration.ZERO)
    }

    @Test
    fun `round tick steps at least the given pixels apart`() {
        assertEquals(s(60), RunTimeline.tickStep(s(366), 600, 80))
        assertEquals(s(1), RunTimeline.tickStep(s(10), 1000, 50))
        assertEquals(s(3600), RunTimeline.tickStep(s(36000), 800, 60))
        assertEquals(s(1), RunTimeline.tickStep(Duration.ZERO, 800, 60))
    }

    @Test
    fun `durations as text`() {
        assertEquals("0s", RunTimeline.text(Duration.ZERO))
        assertEquals("45s", RunTimeline.text(s(45)))
        assertEquals("2m", RunTimeline.text(s(120)))
        assertEquals("2m 30s", RunTimeline.text(s(150)))
        assertEquals("1h", RunTimeline.text(s(3600)))
        assertEquals("1h 5m", RunTimeline.text(s(3900)))
    }
}
