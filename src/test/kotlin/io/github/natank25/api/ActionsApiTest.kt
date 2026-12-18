package io.github.natank25.api

import io.github.natank25.api.model.RunState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ActionsApiTest {
    private val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
    private fun api(http: HttpExecutor) = ActionsApi(GitHubRestClient(GitHubServer.GITHUB_COM, token = { "test-token" }, http = http))

    @Test
    fun `runs of a branch, newest first, with their state`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("workflowRuns.json")) }
        val runs = api(http).runs(repo, "dark-theme")
        assertEquals("https://api.github.com/repos/octo/hello/actions/runs?per_page=30&branch=dark-theme", http.requests.single().url)
        assertEquals(listOf(9001L, 9000L), runs.map { it.id })
        val run = runs[0]
        assertEquals("Build", run.workflow)
        assertEquals("Add dark theme", run.title)
        assertEquals(42, run.number)
        assertEquals(2, run.attempt)
        assertEquals(RunState.IN_PROGRESS, run.state)
        assertEquals("mona", run.actor)
        assertEquals(Instant.parse("2026-12-17T09:00:05Z"), run.startedAt)
        assertEquals(RunState.FAILURE, runs[1].state)
        assertNull(runs[1].branch)
        assertNull(runs[1].startedAt)
        api(http).runs(repo, null)
        assertEquals("https://api.github.com/repos/octo/hello/actions/runs?per_page=30", http.requests.last().url)
    }

    @Test
    fun `a run's latest jobs with their steps`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("workflowJobs.json")) }
        val job = api(http).jobs(repo, 9001).single()
        assertEquals("https://api.github.com/repos/octo/hello/actions/runs/9001/jobs?filter=latest&per_page=100", http.requests.single().url)
        assertEquals(RunState.FAILURE, job.state)
        assertEquals(listOf(RunState.SUCCESS, RunState.FAILURE, RunState.SKIPPED), job.steps.map { it.state })
        assertEquals("2m 14s", RunState.duration(job.startedAt, job.completedAt))
    }

    @Test
    fun `re-run, re-run failed jobs and cancel`() = runBlocking {
        val http = FakeHttpExecutor { HttpResponse(201, emptyMap(), "{}") }
        api(http).rerun(repo, 9000, failedOnly = false)
        api(http).rerun(repo, 9000, failedOnly = true)
        api(http).cancel(repo, 9001)
        api(http).rerunJob(repo, 77)
        assertEquals(
            listOf(
                "POST https://api.github.com/repos/octo/hello/actions/runs/9000/rerun",
                "POST https://api.github.com/repos/octo/hello/actions/runs/9000/rerun-failed-jobs",
                "POST https://api.github.com/repos/octo/hello/actions/runs/9001/cancel",
                "POST https://api.github.com/repos/octo/hello/actions/jobs/77/rerun",
            ),
            http.requests.map { "${it.method} ${it.url}" },
        )
    }

    @Test
    fun `a log's redirect to another host is followed without the token`() = runBlocking {
        val http = FakeHttpExecutor { request ->
            if (request.url.startsWith("https://api.github.com/")) HttpResponse(302, mapOf("Location" to "https://logs.example.invalid/77.txt?sig=1"), "")
            else ok("2026-12-17T09:00:10.1234567Z hello\n")
        }
        assertEquals("2026-12-17T09:00:10.1234567Z hello\n", api(http).jobLog(repo, 77))
        assertEquals("Bearer test-token", http.requests[0].headers["Authorization"])
        assertEquals("GET https://logs.example.invalid/77.txt?sig=1", "${http.requests[1].method} ${http.requests[1].url}")
        assertNull(http.requests[1].headers["Authorization"])
    }

    @Test
    fun `states from status and conclusion`() {
        assertEquals(RunState.QUEUED, RunState.of("requested", null))
        assertEquals(RunState.WAITING, RunState.of("waiting", null))
        assertEquals(RunState.CANCELLED, RunState.of("completed", "cancelled"))
        assertEquals(RunState.FAILURE, RunState.of("completed", "startup_failure"))
        assertEquals(RunState.NEUTRAL, RunState.of("completed", "neutral"))
        assertEquals("45s", RunState.duration(Instant.EPOCH, Instant.EPOCH.plusSeconds(45)))
        assertEquals("1h 3m", RunState.duration(Instant.EPOCH, Instant.EPOCH.plusSeconds(3780)))
        assertNull(RunState.duration(null, Instant.EPOCH))
    }

    @Test
    fun `workflows, a workflow file, the default branch and a dispatch`() = runBlocking {
        val encoded = java.util.Base64.getMimeEncoder().encodeToString("on: workflow_dispatch\n".toByteArray())
        val http = FakeHttpExecutor { request ->
            when {
                request.url.contains("/actions/workflows?") -> ok("""{"workflows":[{"id":5,"name":"Deploy","path":".github/workflows/deploy.yml","state":"active"},{"id":6,"name":"Old","path":"o.yml","state":"disabled_manually"}]}""")
                request.url.contains("/contents/") && request.url.contains("ref=gone") -> HttpResponse(404, emptyMap(), """{"message":"Not Found"}""")
                request.url.contains("/contents/") -> ok("{\"content\":${kotlinx.serialization.json.JsonPrimitive(encoded)},\"encoding\":\"base64\"}")
                request.url.endsWith("/repos/octo/hello") -> ok("""{"default_branch":"main"}""")
                else -> HttpResponse(204, emptyMap(), "")
            }
        }
        val api = api(http)
        val workflows = api.workflows(repo)
        assertEquals(listOf(true, false), workflows.map { it.active })
        assertEquals("on: workflow_dispatch\n", api.fileText(repo, ".github/workflows/deploy.yml", "dark-theme"))
        assertTrue(http.requests.last().url.endsWith("/repos/octo/hello/contents/.github/workflows/deploy.yml?ref=dark-theme"))
        assertNull(api.fileText(repo, ".github/workflows/deploy.yml", "gone"))
        assertEquals("main", api.defaultBranch(repo))
        api.dispatch(repo, 5, "main", mapOf("environment" to "staging"))
        val dispatch = http.requests.last()
        assertEquals("POST https://api.github.com/repos/octo/hello/actions/workflows/5/dispatches", "${dispatch.method} ${dispatch.url}")
        assertEquals("""{"ref":"main","inputs":{"environment":"staging"}}""", dispatch.rawBody)
    }
}
