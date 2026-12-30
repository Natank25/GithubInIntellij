package io.github.natank25.actions.graphs

import io.github.natank25.api.fixture
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class JobGraphTest {
    private fun at(time: String): Instant = Instant.parse("2026-12-30T$time")

    private fun job(id: Long, name: String, started: String? = null, completed: String? = null, state: RunState = RunState.SUCCESS) =
        WorkflowJob(id, name, state, started?.let(::at), completed?.let(::at), "", emptyList())

    private fun fileJob(id: String, name: String? = null, needs: List<String> = emptyList(), matrix: Boolean = false, uses: String? = null) =
        FileJob(id, name, needs, matrix, uses)

    /** This repository's run 52785600960 of `build.yml`. */
    private val buildJobs = listOf(
        job(1, "Verify plugin", "15:54:34Z", "15:59:14Z"),
        job(2, "Build", "15:54:34Z", "15:57:37Z"),
        job(3, "Test", "15:54:33Z", "15:57:34Z"),
        job(4, "Release draft", "15:59:21Z", "16:00:32Z"),
    )

    @Test
    fun `reads this repository's workflow`() {
        val jobs = WorkflowJobs.parse(fixture("workflows/build.yml"))!!
        assertEquals(listOf("build", "test", "verify", "releaseDraft"), jobs.map { it.id })
        assertEquals(listOf("Build", "Test", "Verify plugin", "Release draft"), jobs.map { it.name })
        assertEquals(listOf("build", "test", "verify"), jobs.last().needs)
        assertFalse(jobs.any { it.matrix })
    }

    @Test
    fun `needs as a string or a list, matrices, reusable workflows, and files that aren't workflows`() {
        val jobs = WorkflowJobs.parse("""
            jobs:
              lint: { runs-on: ubuntu-latest }
              test:
                needs: lint
                strategy: { matrix: { os: [ubuntu, windows] } }
              deploy:
                needs: [lint, test]
                uses: ./.github/workflows/deploy.yml
        """.trimIndent())!!
        assertEquals(listOf(emptyList(), listOf("lint"), listOf("lint", "test")), jobs.map { it.needs })
        assertEquals(listOf(false, true, false), jobs.map { it.matrix })
        assertEquals("./.github/workflows/deploy.yml", jobs.last().uses)
        assertNull(WorkflowJobs.parse("jobs: [1, 2"))
        assertNull(WorkflowJobs.parse("name: no jobs"))
    }

    @Test
    fun `only the repository's workflow files are read`() {
        assertEquals(".github/workflows/build.yml", WorkflowJobs.readablePath(".github/workflows/build.yml"))
        assertEquals(".github/workflows/build.yml", WorkflowJobs.readablePath(".github/workflows/build.yml@refs/heads/main"))
        assertNull(WorkflowJobs.readablePath("dynamic/dependabot/dependabot-updates"))
        assertNull(WorkflowJobs.readablePath(".github/workflows/"))
    }

    @Test
    fun `the API's names are matched to the file's jobs`() {
        val file = listOf(
            fileJob("build"),
            fileJob("test", matrix = true),
            fileJob("named", name = "Lint \${{ inputs.target }}"),
            fileJob("legs", name = "Check \${{ matrix.os }}", matrix = true),
            fileJob("deploy", name = "Deploy", uses = "./.github/workflows/deploy.yml"),
        )
        val jobs = listOf(
            job(1, "build"), job(2, "test (ubuntu, 17)"), job(3, "test (windows, 21)"), job(4, "Lint docs"),
            job(5, "Check macos"), job(6, "Deploy / upload"), job(7, "Deploy (prod) / upload"), job(8, "Something else"),
        )
        assertEquals(
            mapOf(1L to "build", 2L to "test", 3L to "test", 4L to "named", 5L to "legs", 6L to "deploy"),
            JobMatching.match(file, jobs),
        )
    }

    @Test
    fun `the most specific pattern wins and a tie stays unmatched`() {
        val file = listOf(fileJob("any", name = "\${{ matrix.name }}"), fileJob("build"), fileJob("a", name = "Same"), fileJob("b", name = "Same"))
        assertEquals(mapOf(1L to "build", 2L to "any"), JobMatching.match(file, listOf(job(1, "build"), job(2, "nightly"), job(3, "Same"))))
    }

    @Test
    fun `layers follow the needs, and the critical path is the chain that ended last`() {
        val graph = JobGraph.of(WorkflowJobs.parse(fixture("workflows/build.yml")), buildJobs)
        assertNull(graph.note)
        assertEquals(listOf(listOf("build", "test", "verify"), listOf("releaseDraft")), graph.layers)
        assertEquals("Verify plugin ended last before Release draft started", listOf("verify", "releaseDraft"), graph.criticalPath)
        assertEquals(setOf(1L, 4L), graph.criticalJobIds)
        assertEquals("verify", graph.nodeOf(1)?.key)
    }

    @Test
    fun `a matrix is one node with its legs, its state the worst, its time from first start to last end`() {
        val file = listOf(fileJob("test", matrix = true), fileJob("deploy", needs = listOf("test")))
        val jobs = listOf(
            job(1, "test (a)", "10:00:00Z", "10:05:00Z"),
            job(2, "test (b)", "10:00:10Z", "10:09:00Z", RunState.FAILURE),
            job(3, "deploy", "10:09:05Z", "10:09:06Z", RunState.SKIPPED),
        )
        val graph = JobGraph.of(file, jobs)
        val test = graph.nodes.getValue("test")
        assertTrue(test.group)
        assertEquals(RunState.FAILURE, test.state)
        assertEquals(1, test.passed)
        assertEquals(at("10:00:00Z"), test.startedAt)
        assertEquals(at("10:09:00Z"), test.completedAt)
        assertEquals("the slowest leg is the critical one", setOf(2L, 3L), graph.criticalJobIds)
    }

    @Test
    fun `layers keep a node near the jobs it needs`() {
        val file = listOf(fileJob("a"), fileJob("b"), fileJob("c"), fileJob("onB", needs = listOf("b")), fileJob("onA", needs = listOf("a")))
        assertEquals(listOf(listOf("a", "b", "c"), listOf("onA", "onB")), JobGraph.of(file, emptyList()).layers)
    }

    @Test
    fun `an unfinished run has no critical path yet, and jobs not listed yet are queued nodes`() {
        val file = listOf(fileJob("build"), fileJob("deploy", needs = listOf("build")))
        val graph = JobGraph.of(file, listOf(job(1, "build", "10:00:00Z", null, RunState.IN_PROGRESS)))
        assertEquals(emptyList<String>(), graph.criticalPath)
        assertEquals(RunState.QUEUED, graph.nodes.getValue("deploy").state)
    }

    @Test
    fun `without the file, one column of jobs in start order, and unknown jobs are nodes of their own`() {
        val graph = JobGraph.of(null, buildJobs, GraphNote.UNREADABLE)
        assertEquals(GraphNote.UNREADABLE, graph.note)
        assertEquals(1, graph.layers.size)
        assertEquals(listOf("Test", "Verify plugin", "Build", "Release draft"), graph.layers.single().map { graph.nodes.getValue(it).title })
        assertEquals(emptyList<String>(), graph.criticalPath)
        val withUnknown = JobGraph.of(listOf(fileJob("build")), listOf(job(1, "build"), job(2, "mystery")))
        assertEquals(setOf("build", "job:2"), withUnknown.nodes.keys)
    }

    @Test
    fun `a cycle in the needs doesn't loop`() {
        val file = listOf(fileJob("a", needs = listOf("b")), fileJob("b", needs = listOf("a")))
        assertEquals(2, JobGraph.of(file, emptyList()).layers.flatten().size)
    }
}
