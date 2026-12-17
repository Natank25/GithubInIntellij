# CI failures in the code

The annotations GitHub attaches to check runs (compiler errors, failed tests, lint warnings, at a file and line)
shown in the editor on the lines they are about, with "Re-run" and the job's log at hand, so a red CI is explained
without opening a log. One milestone (CI1).

## What GitHub offers

- REST, through `GitHubRestClient`:
  - `GET /repos/{owner}/{repo}/commits/{ref}/check-runs?per_page=100` (`check_runs`: id, name, status,
    conclusion, html_url, `output.annotations_count`, `app.slug`; the latest run of each check by default). An
    unknown commit (not pushed) answers 422 or 404.
  - `GET /repos/{owner}/{repo}/check-runs/{id}/annotations?per_page=100`: path (from the repository's root),
    start_line, end_line, start_column, end_column, annotation_level (`notice`, `warning`, `failure`), title,
    message, raw_details. A finished check run's annotations don't change, so they are read once.
  - For GitHub Actions (`app.slug` = `github-actions`) a check run's id is its job's id: re-run with
    `POST /repos/{owner}/{repo}/actions/jobs/{id}/rerun`, the log with `.../actions/jobs/{id}/logs`.
- Needs the `repo` scope (classic tokens, the GitHub CLI's) or Checks read permission (fine-grained).

## CI1

Written (2026-12-17) on the `ci-annotations` branch, waiting for a manual check in `runIde`. As planned.

- API: `ChecksApi` (check runs of a commit, a check run's annotations) and models (`CheckRun`,
  `CheckAnnotation`, `AnnotationLevel`); `ActionsApi.rerunJob`.
- `checks/CiAnnotationsLoader` (no Swing): which commit's checks to show: the checked-out commit, else (not
  pushed, or no checks) the upstream branch's commit; reads the annotations of finished check runs once.
- `checks/CiAnnotationsService` (project): the selected repository's checks for the checked-out branch, read at
  startup, when Git's state changes (checkout, commit, push, fetch), and every 30 seconds while a check is
  unfinished. Also the annotated files' text at that commit (`git cat-file`), so lines edited since are mapped.
- `checks/CiAnnotator`: an `ExternalAnnotator` for every language. Each annotation on its lines (failure: error,
  warning: warning, notice: weak warning), "CI (check name): message" with the title and raw details in the
  tooltip. Lines moved by local edits follow (a diff of the commit's text and the document, through
  `LocalEdits`); annotations on lines changed since are dropped, since the code they were about is gone.
  Annotations on paths that are no file (GitHub Actions' own, on `.github`) are not shown.
- Alt+Enter on an annotation: "Re-run Job '…'" and "Show Log of '…'" (GitHub Actions checks only; the log opens
  as in the GitHub Actions tool window), "Open Check '…' in Browser".
- Settings > Tools > GH InPlace: "Show CI annotations in the editor" (on).
- Tests: the API (paths, parsing, re-run), the loader (commit fallback, finished runs only, cache), line mapping,
  the annotator in a platform test (severities, messages, moved and edited lines, paths that are no file).
