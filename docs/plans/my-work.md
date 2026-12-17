# "My work" across repositories

One view of what waits for the user in every repository, not only the selected one: pull requests waiting for
their review, their own open pull requests and the issues assigned to them. One milestone (W1).

## What GitHub offers

- GraphQL `search(type: ISSUE)` without a `repo:` qualifier spans every repository the token can see. Three
  aliased searches in one request (`user/myWork`):
  - `is:open is:pr review-requested:@me archived:false` (requests to the user and to their teams),
  - `is:open is:pr author:@me archived:false`,
  - `is:open is:issue assignee:@me archived:false`,
  each `sort:updated-desc`, the first 50, with the total. Nodes carry `__typename` and `repository { name owner }`,
  so each item knows its repository.

## W1

Written (2026-12-17) on the `my-work` branch, waiting for a manual check in `runIde`.

- API: `MyWorkApi` and models `WorkItem` (an issue or pull request with its `RepoCoordinates`), `WorkSection`,
  `MyWork`.
- `mywork/MyWorkViewModel` (no Swing): the server's work, refresh and quiet refresh, failures keep what is shown;
  another server starts empty.
- Tool window "GitHub My Work" (left, secondary, next to the issue and pull request lists): the selected
  repository's server, github.com without one. A tree of three sections ("Waiting for my review", "My open pull
  requests", "Issues assigned to me") with their counts ("50 of 73" when GitHub found more); each row: state icon,
  title, and in grey `owner/name#N`, when it was updated, and for pull requests the author, review state and
  checks. Double-click or Enter opens the tab. The right-click menu is the issue list's or the pull request list's
  (the panel provides `IssueDataKeys.ISSUE` / `PullRequestDataKeys.PULL_REQUEST` and `IssueDataKeys.REPO`).
  Toolbar: Refresh, Open Review Requests in Browser. Reads again quietly after changes made in the IDE
  (`IssuesChangedListener`, `PullRequestsChangedListener`) and through `LiveRefresh`.
- Tests: the API (queries, sections, repositories, other nodes skipped), the view model, the panel's tree and
  texts.
