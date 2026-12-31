package io.github.natank25.actions.logs

import io.github.natank25.actions.JobLogs
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowStep
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * A job's log split by step, for folding. [text] has a header line per step ("Run tests   4m 12s") followed by its
 * lines; [steps] says where each is, [groups] GitHub's `##[group]` blocks, [errors] and [warnings] the lines GitHub
 * marked. Lines are 0-based.
 */
data class JobLogText(
    val text: String,
    val steps: List<StepSection> = emptyList(),
    val groups: List<LineRange> = emptyList(),
    val errors: List<Int> = emptyList(),
    val warnings: List<Int> = emptyList(),
)

/** [header]: the step's line, [nameLength] the length of its name in it; its log is [header] + 1 to [last]. */
data class StepSection(val step: WorkflowStep, val header: Int, val nameLength: Int, val last: Int) {
    val hasLines: Boolean get() = last > header
}

/** A block: its title line [header], its content to [last]. */
data class LineRange(val header: Int, val last: Int)

/**
 * Splits a job's raw log (with GitHub's timestamps) by its steps. GitHub's job log doesn't mark where steps start,
 * but each line has a time and each step a start: a line belongs to the last step started before its second. A step
 * started in the same second as the line only takes it from its first line (`##[group]Run`, "Post job cleanup.",
 * "Cleaning up orphan processes"; one step per such line, a step started up to a second after it too) or once the
 * previous step had finished, so the end of the previous step stays with it. No Swing.
 */
object JobLogSections {
    private val TIMESTAMP = Regex("^(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d+)?Z) ")
    private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")

    /** The first line of a run step, of a post step, and of "Complete job". */
    private val STEP_STARTS = listOf("##[group]Run ", "Post job cleanup.", "Cleaning up orphan processes")

    fun parse(log: String, steps: List<WorkflowStep>): JobLogText {
        val started = steps.filter { it.startedAt != null }.sortedBy { it.number }
        val byStep = List(started.size.coerceAtLeast(1)) { mutableListOf<String>() }
        var current = 0
        for (raw in log.removePrefix("\uFEFF").lineSequence()) {
            val line = ANSI.replace(raw.removeSuffix("\r"), "")
            val match = TIMESTAMP.find(line)
            val body = if (match != null) line.substring(match.range.last + 1) else line
            val at = match?.let { runCatching { Instant.parse(it.groupValues[1]) }.getOrNull() }
            if (at != null) {
                val second = at.truncatedTo(ChronoUnit.SECONDS)
                var marker = STEP_STARTS.any { body.startsWith(it) }
                while (current + 1 < started.size) {
                    val next = started[current + 1].startedAt!!
                    // The current step finished before this second: the line can't be its.
                    val over = started[current].completedAt?.let { it < second } == true
                    when {
                        second > next || (second == next && over) -> current++
                        // A step's first line starts one step only, even when GitHub's start (whole seconds) is a little later.
                        marker && !next.isAfter(second.plusSeconds(1)) -> {
                            current++
                            marker = false
                        }
                        else -> break
                    }
                }
            }
            byStep[current] += body
        }
        if (started.isEmpty()) return plain(byStep[0])

        val out = Lines()
        val sections = mutableListOf<StepSection>()
        // Every step in order; skipped ones as a header alone.
        for (step in steps.sortedBy { it.number }) {
            val index = started.indexOf(step)
            val name = step.name
            val duration = RunState.duration(step.startedAt, step.completedAt)
            val header = out.add(if (duration != null) "$name   $duration" else name)
            if (index >= 0) out.addAll(byStep[index].dropLastWhile { it.isBlank() })
            sections += StepSection(step, header, name.length, out.size - 1)
        }
        return JobLogText(out.text(), sections, out.groups, out.errors, out.warnings)
    }

    /** A log without steps (none known): cleaned, with its groups and marks. */
    private fun plain(lines: List<String>): JobLogText {
        val out = Lines()
        out.addAll(lines)
        return JobLogText(out.text(), emptyList(), out.groups, out.errors, out.warnings)
    }

    /** The lines written out, GitHub's markers turned into text and ranges; a step's open groups end with it. */
    private class Lines {
        private val lines = mutableListOf<String>()
        val groups = mutableListOf<LineRange>()
        val errors = mutableListOf<Int>()
        val warnings = mutableListOf<Int>()
        val size get() = lines.size

        fun add(line: String): Int {
            lines += line
            return lines.size - 1
        }

        fun addAll(body: List<String>) {
            val open = ArrayDeque<Int>()
            for (line in body) {
                when {
                    line.startsWith("##[group]") -> open.addLast(add(line.removePrefix("##[group]")))
                    line.startsWith("##[endgroup]") -> open.removeLastOrNull()?.let { groups += LineRange(it, size - 1) }
                    line.startsWith("##[error]") -> errors += add("Error: " + line.removePrefix("##[error]"))
                    line.startsWith("##[warning]") -> warnings += add("Warning: " + line.removePrefix("##[warning]"))
                    else -> add(JobLogs.clean(line))
                }
            }
            while (open.isNotEmpty()) groups += LineRange(open.removeLast(), size - 1)
        }

        fun text() = lines.joinToString("\n")
    }
}
