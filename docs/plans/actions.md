# Actions runs

The repository's GitHub Actions workflow runs in a "GitHub Actions" tool window, for the checked-out branch by
default, with their jobs and steps, logs, and re-run / cancel. One milestone (A1).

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
