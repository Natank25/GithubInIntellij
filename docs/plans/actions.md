# Actions runs

The repository's GitHub Actions workflow runs in a "GitHub Actions" tool window, for the checked-out branch by
default, with their jobs and steps, logs, and re-run / cancel. One milestone (A1). Graphs (A3 to A6) are planned
in [Actions graphs](actions-graphs.md).

## What GitHub offers

- REST only for re-running (GraphQL reaches runs through check suites but can't re-run or cancel), so everything
  goes through `GitHubRestClient`:
  - `GET /repos/{owner}/{repo}/actions/runs?branch=&per_page=` (`workflow_runs`: id, name, display_title,
    run_number, run_attempt, event, status, conclusion, head_branch, head_sha, html_url, actor, created_at,
    updated_at, run_started_at);
  - `GET .../actions/runs/{id}/jobs` (jobs with their steps; `filter=latest`, the latest attempt);
  - `POST .../actions/runs/{id}/rerun`, `.../rerun-failed-jobs`, `.../cancel`;
  - `GET .../actions/jobs/{id}/logs`: a redirect to the log's plain text on another host, which must not get our
    token (the client follows redirects itself, dropping `Authorization` off GitHub's host).
- Needs the `repo` scope (classic tokens, the GitHub CLI's) or Actions permission (fine-grained).

## A1

Written (2026-12-17) on the `actions` branch, waiting for a manual check in `runIde`. As planned. Double-click a
run to open it in the browser, a job (or Enter) to show its log; logs of unfinished jobs aren't offered.

- API: `ActionsApi` and models (`WorkflowRun`, `WorkflowJob`, `WorkflowStep`, `RunState` from status and
  conclusion: queued, waiting, in progress, success, failure, cancelled, skipped, neutral); redirects in
  `GitHubRestClient`.
- `ActionsViewModel` (no Swing): runs of the branch or of every branch, the selected run's jobs, reading again every
  10 seconds while a shown run or job is unfinished and every minute otherwise, re-run (all or failed jobs) and
  cancel followed by a read; failures reported.
- Tool window (bottom): the repository selected in the GitHub Issues tool window; "All branches" or the checked-out
  branch's (its upstream's name; follows checkouts); runs list (state, title, workflow and number, branch, event,
  actor, time, duration); the selected run's jobs and steps below. Toolbar and menus: Refresh, Re-run All Jobs,
  Re-run Failed Jobs, Cancel, Open in Browser; on a job, Show Log (read-only editor tab, colour codes removed)
  and Open in Browser.
- Tests: the API (paths, parsing, redirects without the token), states and durations, log cleaning, the view
  model (branch filter, polling while active, re-run and cancel, failures).

## A2: Run a workflow by hand

Written (2026-12-17) on the `run-workflow` branch, waiting for a manual check in `runIde`.

- REST: `GET .../actions/workflows` (active ones are offered), the workflow file through
  `GET .../contents/{path}?ref=` (base64), `GET /repos/{owner}/{repo}` for the default branch, and
  `POST .../actions/workflows/{id}/dispatches` with `ref` and `inputs`.
- `WorkflowInputs` (no Swing): `on.workflow_dispatch.inputs` read with the IDE's bundled SnakeYAML
  (`SafeConstructor`; YAML 1.1 reads the key `on` as `true`), types string, boolean, choice, number and
  environment; required and number checks; only filled values are sent, so GitHub applies the defaults.
- "Run Workflow…" in the tool window's toolbar: a popup of the active workflows, then `RunWorkflowDialog`: the branch
  (the shown branch's, else the default branch; any remote branch can be typed or picked) and one field per input
  (text, checkbox, drop-down), with their defaults and descriptions. The inputs are those of the file on the
  branch first shown; choosing another branch doesn't read its file again. A workflow without `workflow_dispatch`
  gets a message. The runs list reads again a few seconds after GitHub accepts the run.
- Tests: the API (workflows, file text, 404, default branch, dispatch body), `WorkflowInputs`.
