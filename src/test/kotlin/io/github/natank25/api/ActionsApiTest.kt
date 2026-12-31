package io.github.natank25.api

import io.github.natank25.api.model.Artifact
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
        assertEquals(161335L, run.workflowId)
        assertEquals(".github/workflows/build.yml", run.path)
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
        assertEquals("waited for a runner", "7s", RunState.duration(job.createdAt, job.startedAt))
        assertEquals(2, job.attempt)
    }

    @Test
    fun `one job with its steps`() = runBlocking {
        val body = kotlinx.serialization.json.Json.parseToJsonElement(fixture("workflowJobs.json")).let { (it as kotlinx.serialization.json.JsonObject)["jobs"]!!.let { jobs -> (jobs as kotlinx.serialization.json.JsonArray)[0].toString() } }
        val http = FakeHttpExecutor { ok(body) }
        val job = api(http).job(repo, 77)
        assertEquals("https://api.github.com/repos/octo/hello/actions/jobs/77", http.requests.single().url)
        assertEquals("test (ubuntu)", job.name)
        assertEquals(3, job.steps.size)
    }

    @Test
    fun `a run's artifacts, and a download that leaves the token at GitHub`() = runBlocking {
        val list = """{"total_count":2,"artifacts":[
            {"id":5,"name":"plugin","size_in_bytes":4629453,"expired":false,"expires_at":"2027-03-30T23:32:27Z"},
            {"id":6,"name":"old","size_in_bytes":10,"expired":true,"expires_at":"2026-01-01T00:00:00Z"}]}"""
        val http = FakeHttpExecutor { request ->
            if (request.url.endsWith("/zip")) HttpResponse(302, mapOf("Location" to "https://blobs.example.invalid/a.zip?sig=1"), "")
            else ok(list)
        }
        http.downloadBytes = byteArrayOf(1, 2, 3)
        val artifacts = api(http).artifacts(repo, 9001)
        assertEquals("https://api.github.com/repos/octo/hello/actions/runs/9001/artifacts?per_page=100", http.requests[0].url)
        assertEquals(listOf(Artifact(5, "plugin", 4629453, false, Instant.parse("2027-03-30T23:32:27Z")),
            Artifact(6, "old", 10, true, Instant.parse("2026-01-01T00:00:00Z"))), artifacts)

        val target = java.nio.file.Files.createTempFile("artifact", ".zip")
        try {
            api(http).downloadArtifact(repo, 5, target) { _, _ -> }
            assertEquals("https://api.github.com/repos/octo/hello/actions/artifacts/5/zip", http.requests[1].url)
            assertEquals("Bearer test-token", http.requests[1].headers["Authorization"])
            val download = http.requests[2]
            assertEquals("DOWNLOAD", download.method)
            assertEquals("https://blobs.example.invalid/a.zip?sig=1", download.url)
            assertEquals("no token to another host", null, download.headers["Authorization"])
            assertEquals(3, java.nio.file.Files.size(target))
        } finally {
            java.nio.file.Files.deleteIfExists(target)
        }
    }

    @Test
    fun `a workflow's completed runs, of a branch when asked`() = runBlocking {
        val http = FakeHttpExecutor { ok(fixture("workflowRuns.json")) }
        val runs = api(http).workflowRuns(repo, 161335, "main", 30)
        assertEquals(
            "https://api.github.com/repos/octo/hello/actions/workflows/161335/runs?status=completed&exclude_pull_requests=true&per_page=30&branch=main",
            http.requests.single().url,
        )
        assertEquals(listOf(9001L, 9000L), runs.map { it.id })
        api(http).workflowRuns(repo, 161335, null, 500)
        assertEquals("at most 100, no branch",
            "https://api.github.com/repos/octo/hello/actions/workflows/161335/runs?status=completed&exclude_pull_requests=true&per_page=100",
            http.requests.last().url)
    }

    @Test
    fun `every attempt's jobs, page after page`() = runBlocking {
        val next = mapOf("Link" to "<https://api.github.com/repositories/1/actions/runs/9001/jobs?page=2>; rel=\"next\"")
        val http = FakeHttpExecutor { request ->
            if (request.url.endsWith("page=1")) HttpResponse(200, next, fixture("workflowJobs.json"))
            else ok("""{"total_count": 2, "jobs": [{"id": 78, "name": "build", "run_attempt": 1, "steps": []}]}""")
        }
        val jobs = api(http).jobsOfAllAttempts(repo, 9001)
        assertEquals(
            listOf(
                "https://api.github.com/repos/octo/hello/actions/runs/9001/jobs?filter=all&per_page=100&page=1",
                "https://api.github.com/repos/octo/hello/actions/runs/9001/jobs?filter=all&per_page=100&page=2",
            ),
            http.requests.map { it.url },
        )
        assertEquals(listOf(77L to 2, 78L to 1), jobs.map { it.id to it.attempt })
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
