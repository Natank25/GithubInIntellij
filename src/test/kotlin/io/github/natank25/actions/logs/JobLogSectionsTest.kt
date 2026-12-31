package io.github.natank25.actions.logs

import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JobLogSectionsTest {
    private fun at(s: String) = Instant.parse("2026-12-30T10:00:${s}Z")
    private fun step(n: Int, name: String, start: String?, end: String?, state: RunState = RunState.SUCCESS) =
        WorkflowStep(n, name, state, start?.let(::at), end?.let(::at))

    private val steps = listOf(
        step(1, "Set up job", "00", "02"),
        step(2, "Run tests", "02", "09", RunState.FAILURE),
        step(3, "Upload results", null, null, RunState.SKIPPED),
        step(4, "Post Checkout", "09", "10"),
        step(5, "Complete job", "11", "11"),
    )

    private val log = listOf(
        "\uFEFF2026-12-30T10:00:00.1000000Z Current runner version: '2.330.0'",
        "2026-12-30T10:00:01.0000000Z ##[group]Runner Image",
        "2026-12-30T10:00:01.1000000Z Image: ubuntu-24.04",
        "2026-12-30T10:00:01.2000000Z ##[endgroup]",
        // Same second as step 2's start, before its first line: still step 1.
        "2026-12-30T10:00:02.0500000Z Complete job name: test",
        "2026-12-30T10:00:02.3000000Z ##[group]Run ./gradlew test",
        "2026-12-30T10:00:02.3100000Z \u001B[36;1m./gradlew test\u001B[0m",
        "2026-12-30T10:00:02.3200000Z ##[endgroup]",
        "2026-12-30T10:00:08.0000000Z FooTest > bar FAILED",
        "2026-12-30T10:00:08.5000000Z ##[error]Process completed with exit code 1.",
        "2026-12-30T10:00:09.0100000Z ##[warning]A tail line of the failed step",
        "2026-12-30T10:00:09.2000000Z Post job cleanup.",
        "2026-12-30T10:00:09.3000000Z git version 2.50.0",
        "2026-12-30T10:00:11.0000000Z Cleaning up orphan processes",
        "",
    ).joinToString("\r\n")

    @Test
    fun `a job's log split by its steps, with GitHub's groups and marks`() {
        val parsed = JobLogSections.parse(log, steps)
        val lines = parsed.text.lines()
        assertEquals(
            listOf(
                "Set up job   2s", "Current runner version: '2.330.0'", "Runner Image", "Image: ubuntu-24.04", "Complete job name: test",
                "Run tests   7s", "Run ./gradlew test", "./gradlew test", "FooTest > bar FAILED", "Error: Process completed with exit code 1.",
                "Warning: A tail line of the failed step",
                "Upload results",
                "Post Checkout   1s", "Post job cleanup.", "git version 2.50.0",
                "Complete job   0s", "Cleaning up orphan processes",
            ),
            lines,
        )
        assertEquals(listOf(0 to 4, 5 to 10, 11 to 11, 12 to 14, 15 to 16), parsed.steps.map { it.header to it.last })
        assertEquals("the skipped step has no lines", false, parsed.steps[2].hasLines)
        assertEquals("Set up job".length, parsed.steps[0].nameLength)
        assertEquals(listOf(LineRange(2, 3), LineRange(6, 7)), parsed.groups)
        assertEquals(listOf(9), parsed.errors)
        assertEquals(listOf(10), parsed.warnings)
    }

    @Test
    fun `without steps the log is only cleaned`() {
        val parsed = JobLogSections.parse(log, emptyList())
        assertTrue(parsed.steps.isEmpty())
        assertEquals("Current runner version: '2.330.0'", parsed.text.lines().first())
        assertEquals(2, parsed.groups.size)
    }

    @Test
    fun `a group left open ends with its step`() {
        val parsed = JobLogSections.parse("2026-12-30T10:00:03.0000000Z ##[group]Run make\n2026-12-30T10:00:04.0000000Z building", steps.take(2))
        assertEquals(listOf(LineRange(2, 3)), parsed.groups)
    }

    @Test
    fun `steps starting in one second take one first line each, and a start a second late still takes its first line`() {
        val steps = listOf(
            step(1, "Build", "00", "05"),
            step(2, "Post A", "05", "05"),
            step(3, "Post B", "05", "06"),
            step(4, "Complete job", "07", "07"),
        )
        val log = listOf(
            "2026-12-30T10:00:04.0000000Z building",
            "2026-12-30T10:00:05.1000000Z Post job cleanup.",
            "2026-12-30T10:00:05.2000000Z Post job cleanup.",
            "2026-12-30T10:00:05.3000000Z cleaning B",
            // GitHub says the last step started at :07; its first line came at :06.
            "2026-12-30T10:00:06.9000000Z Cleaning up orphan processes",
        ).joinToString("\n")
        val parsed = JobLogSections.parse(log, steps)
        val lines = parsed.text.lines()
        assertEquals(listOf(listOf("building"), listOf("Post job cleanup."), listOf("Post job cleanup.", "cleaning B"), listOf("Cleaning up orphan processes")),
            parsed.steps.map { lines.subList(it.header + 1, it.last + 1) })
    }
}
