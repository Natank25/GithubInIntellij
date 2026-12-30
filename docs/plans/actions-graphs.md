# Actions graphs

Graphs in the "GitHub Actions" tool window ([issue #12](https://github.com/Natank25/GithubInIntellij/issues/12)),
so a run's shape and timing read at a glance: a **timeline** of a run (A3), the run's **job graph** with its
critical path (A4), **duration trends** per workflow (A5) and **reliability** per job (A6). Follows
[Actions runs](actions.md) (A1, A2). Order as the issue suggests: the timeline needs no new data, the graph needs
the workflow file, trends and reliability need the jobs of many runs.

## What GitHub offers

Checked against the REST docs (2026-12-30):

- **Jobs** (`GET .../actions/runs/{id}/jobs`, already read): each job has `created_at`, `started_at`,
  `completed_at` (null until done), `run_attempt`, `head_sha`, `runner_name`, `labels`, and its steps with
  `started_at` / `completed_at`. `filter=latest` (the default, what A1 reads) gives the latest attempt's jobs,
  `filter=all` every attempt's; `per_page` up to 100, so a big matrix with re-runs needs more than one page (the
  client follows `Link: rel="next"`). `.../runs/{id}/attempts/{n}/jobs` gives one attempt's.
- **Runs** have `workflow_id`, `path` (the workflow file), `run_started_at` (this attempt's start) and
  `referenced_workflows` (the reusable workflows called, with `path`, `sha`, `ref`). Read only
  `.github/workflows/` files; if a `path` ever carries an `@ref` suffix, drop it.
- **Seen on this repository's own run** (52785600960, `build.yml`): `path` is `.github/workflows/build.yml`. A job's
  `created_at` is when its `needs` finished, not the run's start: "Release draft" (`needs: [build, test, verify]`)
  was created at 15:59:14, the second "Verify plugin" completed, and started 7 s later. So `created_at` →
  `started_at` is only the wait for a runner, and the timeline needs no workflow file. API job names are the
  file's `name:` values ("Build", "Test", "Verify plugin", "Release draft"); this workflow is a ready test
  fixture for `WorkflowJobs`, the matching and the critical path.
- **Runs of one workflow:** `GET .../actions/workflows/{workflow_id}/runs` with `branch`, `status`, `per_page` (up
  to 100), `exclude_pull_requests`, `head_sha`, `created`.
- **No `needs` anywhere in the API:** it is in the workflow file, read at the run's `head_sha` with the contents
  API (`ActionsApi.fileText(path, ref)`, from A2), parsed with the bundled SnakeYAML like `WorkflowInputs`.
- **Not used:** `GET .../runs/{id}/timing` (`run_duration_ms`). GitHub's docs say it is closing down, and it is
  about billing; durations come from the jobs' own times.

Model changes: `WorkflowJob` gets `createdAt` and `attempt`; `WorkflowRun` gets `workflowId` and `path`.

## Where it shows

- **Run details** (the lower half of the tool window, now the jobs tree) become tabs: **Jobs** (as today),
  **Timeline**, **Graph**. Selecting a job in one tab selects it in the others; double-clicking a job anywhere opens
  its log, as in the tree.
- **Trends and reliability** need room: an editor tab per repository and workflow, "Trends: Build", opened by
  "Show Workflow Trends" on a run (right-click and toolbar). Like the issue graph: `WorkflowTrendsFiles` (one
  virtual file per repository and workflow), an editor provider, the panel.
- Painted Swing components, colors from `JBColor` (light and dark), state colors matching the list's icons (red
  failure, gray skipped and cancelled, green success, yellow waiting); tooltips; no experimental APIs.
- Everything follows the existing polling (every 10 s while the run is unfinished), so an in-progress run's
  timeline and graph grow live.

## A3: Timeline

A Gantt chart of the selected run, from its jobs alone.

- `RunTimeline` (no Swing): from the run and its jobs, one row per job in start order (queued ones last), each with
  a **queued** part (`createdAt` → `startedAt`, waiting for a runner) and a **running** part (`startedAt` →
  `completedAt`, or now while it runs); its steps as sub-rows. The axis starts at the attempt's start
  (`run_started_at`, else the first job's `createdAt`). Skipped jobs and steps have no length: a marker, grayed.
  Times are GitHub's, to the second; a step without times is left out of the bars. The clock is injected.
- `TimelineView` (Swing, painted): job rows with the state icon and name on the left, bars on a shared time axis
  with ticks (seconds, minutes or hours by length), queued parts lighter, a "now" line while the run is in
  progress. A job expands (click its arrow) to its steps; the slowest step of the job is bold. Hover: start, end
  (through `DateFormats.texts`), queued and running time. Scrolls vertically; Ctrl+wheel stretches the time axis.
- Tests: rows and parts from jobs (queued, running, unfinished, skipped, missing times, re-run attempt), the axis
  start, tick spacing; painting in a `BasePlatformTestCase` (no exception, row heights).

## A4: Job graph and critical path

The run's jobs as a graph like GitHub's run summary, left to right, edges from `needs:`.

- `WorkflowJobs` (no Swing): reads the workflow file's `jobs:` (id, `name:`, `needs:` as a string or a list,
  `strategy.matrix`, `uses:` for a reusable workflow) with `SafeConstructor`.
- Matching the API's jobs to the file's ids, which the API doesn't give: a job's API name is its `name:` with
  expressions evaluated, else its id; a matrix leg adds ` (value, value)` unless `name:` uses the matrix; a
  reusable workflow's jobs are `caller / inner`. So each file job becomes a pattern (`${{ … }}` as a wildcard, the
  optional matrix suffix, the optional `/ …` part) and each API job goes to the one job whose pattern matches it;
  an API job matching none, or more than one, is a node of its own without edges.
- `JobGraph` (no Swing): one node per file job, its API jobs as legs (a matrix or reusable workflow is one node
  with "3 of 4 passed" and the legs listed when expanded); its state is the worst of its legs'; its time from its
  legs' first start to their last end. Layers by longest `needs` path, order in a layer by the file's order, then
  by barycenter to keep edges short. Without a file (not found, YAML error, `path` outside
  `.github/workflows/`), one column of jobs in start order with no edges, and a note saying why.
- **Critical path:** from the job that finished last, step back each time to the `needs` job that finished last
  before it started; the chain is what decided the run's length. Shown bold in the graph and highlighted in the
  timeline (A3) once the graph is known. Without `needs`, none is shown.
- `JobGraphCanvas` (Swing, painted): cards with the state stripe, name, duration, legs' count; curved edges;
  click selects (and selects the job in the other tabs), double-click opens the log, expanding a group shows its
  legs. Zoom and pan as `IssueGraphCanvas` does: move its drag-to-pan, Ctrl+wheel zoom and "fit" into a shared
  `ui/ZoomPanCanvas` both use, rather than copying them.
- The file is read once per run (path and sha), cached with the run; reading it costs one request per run shown.
- Tests: `WorkflowJobs` (needs as string or list, matrix, reusable, YAML errors), matching (plain, named, matrix
  with and without matrix in `name:`, `caller / inner`, ambiguous, unmatched), `JobGraph` (layers, order, groups'
  state and time, fallback), the critical path (a chain, parallel branches, unfinished run, a job that never ran),
  painting.

## A5: Duration trends per workflow

The trends tab: the workflow's last runs as a chart.

- Data: `ActionsApi.workflowRuns(workflowId, branch, count)` (`status=completed`; `exclude_pull_requests=true` only
  empties each run's `pull_requests` list to trim the answer, it filters nothing: the branch setting keeps feature
  branches out) and the jobs of each run with `filter=all` (one request per run, needed for A6's attempts too).
- `WorkflowHistory` (no Swing): finished runs never change, so their jobs are cached by run id and attempt (a
  re-run makes a new attempt), in memory, app-level, for the IDE's session. Loading reads the run list, then the
  jobs of the runs not cached, at most four at a time, newest first; the chart fills in as they come. Settings:
  how many runs (30 by default, at most 100) and the branch (the repository's default branch by default; any
  branch; all branches).
- `TrendSeries` (no Swing): per run, its total time (the latest attempt's `run_started_at` to its last job's end)
  and each job's running time (matrix legs: the group's time, the slowest leg); queued time apart. Job identity
  across runs is the file job's id when A4's matching knows it, else the API name without its matrix suffix.
  Runs that were cancelled or skipped are shown, apart, and left out of the averages; the median of the shown runs
  as a line.
- `TrendChart` (Swing): total duration per run, points colored by result, clicking a point selects that run in the
  tool window (and its timeline); below it the per-job breakdown, one line per job (the five slowest by default,
  others from a list), so a job that got slower and the run where it started stand out. Hover: run number, title,
  branch, durations. Painted by us: the platform's `com.intellij.ui.charts` (`LineChart`, in
  `intellij.platform.ide.ui`) is `@ApiStatus.Experimental` for the whole package (its `package-info`).
- Tests: the API (path, parameters, paging), the cache (finished runs read once, a new attempt read again, the
  limit on parallel reads), the series (totals, re-run attempts, matrix groups, renamed jobs, cancelled runs, the
  median), the view model (branch and count changes, partial loads, failures of single runs).

## A6: Reliability per job

Under the trends, from the same runs.

- `JobReliability` (no Swing): per job over the shown runs, one result per run (the latest attempt's) and the
  failure rate (failed among finished, not counting skipped and cancelled). **Flaky:** in one run, the job failed
  in an attempt and passed in a later attempt of the same run (same commit), or it failed and passed in two runs of
  the same `head_sha`. A broken branch fails from a run on until it is fixed; a flaky job alternates on the same
  commit.
- `ReliabilityStrip` (Swing): per job, its name, failure rate, "flaky" when it is, and a row of small squares, one per
  run, colored by result (a square split in two when attempts differ); clicking a square selects that run and job.
- Tests: rates, flaky by attempts and by commit, a job missing from some runs, skipped and cancelled; painting.

## Questions to settle before or during the work

- The trend cache only lasts the IDE session. If reopening the IDE often costs 30 requests too many, keep finished
  runs' jobs on disk (system folder), keyed by repository and run id.
- A workflow changed over time (jobs renamed, added): trends follow job ids, so a renamed `name:` keeps its line,
  a renamed id starts a new one.
- Reusable workflows from other repositories (`uses: owner/repo/.github/workflows/x.yml@ref`): their inner jobs are
  legs of the calling job; their own `needs` aren't read (one more file from another repository).
