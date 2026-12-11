# Plan: pull requests

Pull requests come in five milestones, P1 to P5. Order: P1, P2, then P5 (moved up on 2026-12-11: reviewing
came right after the tab was asked for), then P3 and P4. Each one gets its own branch, must pass
`./gradlew build` and `./gradlew verifyPlugin` (only the known noise), adds tests, and gets a `CHANGELOG.md` entry.
Tick a milestone off in `ROADMAP.md` when it lands.

## Context

Issues management already provides most of the plumbing:
- the GraphQL client, error mapping, paging (`fetchAll`) and fixtures-based tests
- `GitHubRepoContext`, token sources, `PluginScope`
- the list pattern: filter, `SearchQueryBuilder`, a view model with a `StateFlow`, a Swing panel, a cell renderer
- the item tab pattern: `IssueVirtualFile`, a provider, a view model, `TimelineViews`, `CommentComposer`
- pickers (`ChooserPopups`), `LabelChips`, `AvatarCache`, `MarkdownEditor` / `MarkdownPane`, `DateFormats`
- branch linking (`IssueBranches`, `BranchNaming`), and "Closes #N"

A pull request is an issue with more fields in GitHub's API: the same `search` call (`is:pr`), the same comments,
labels, assignees and milestones. Where a piece is generic, P1 to P3 lift it out of `issues/` instead of copying it.

## Decisions

- **Tool window:** our own "GitHub Pull Requests" tool window next to "GitHub Issues", sharing their code. The
  bundled GitHub plugin's "Pull Requests" window can't be extended: its only extension points are for AI review,
  AI summaries, PR title generation, project sharing and gists, and its list and review code is internal. Adding a
  tab to its window would be fragile (it swaps its own contents on sign-in and repository changes). Users who want
  one PR window can remove the bundled one from the sidebar.
- **No `collaborationTools`.** The platform's code-review UI library (`com.intellij.collaboration.*`, used by the
  bundled GitHub and GitLab plugins) is `@ApiStatus.Experimental` in every package. The review UI is built from
  public platform APIs instead: `DiffManager` / `DiffRequestChain` for the diff, `DiffExtension` to decorate diff
  viewers, gutter icons on `RangeHighlighter`s, and `EditorEmbeddedComponentManager` for comment threads inside the
  diff (not `addComponentInlay`, which is experimental).
- **Diffs come from local git.** The project is a clone, so the PR's commits are fetched
  (`refs/pull/N/head`) and diffed with Git4Idea (`GitChangeUtils.getThreeDotDiffOrThrow`). That gives real files
  with highlighting and navigation, and works for large PRs. Fetching goes through a `GitLineHandler`
  `fetch` command, because `GitFetchSupport.fetch(GitFetchSpec…)` is internal; check `GitCommand.FETCH` with the
  verifier in P3 before relying on it.
- **New UI in non-modal windows only.** `MarkdownEditor` previews don't render in modal dialogs (see CLAUDE.md), so
  "Create Pull Request", "Merge" and "Submit Review" are tabs or `MODELESS` dialogs.

## P1: list

- `api/`: `PullRequest` model (number, title, state OPEN / CLOSED / MERGED, `isDraft`, author, base and head
  branch, labels, assignees, review decision, CI rollup state, comment count, updated time). GraphQL
  `pullRequests/searchPullRequests.graphql` on `search(type: ISSUE)` with a `pullRequestFields` fragment,
  including `commits(last: 1) { nodes { commit { statusCheckRollup { state } } } }` for the CI icon.
- `PullRequestFilter` + query building: state (open, closed, merged, all), author, assignee, labels, review
  (`review-requested:@me`, `reviewed-by:@me`, `review:approved` / `changes_requested`), draft, base branch, text.
  `SearchQueryBuilder` is generalized so issues and PRs share escaping and the common qualifiers.
- `PullRequestsRepository` (project service, like `IssuesRepository`), `PullRequestsChangedListener.TOPIC`.
- Tool window "GitHub Pull Requests": filter bar, presets ("Mine", "Review requested", "Assigned"), list with
  paging, toolbar (Refresh, New Pull Request from P4, Open in Browser, Copy Link).
- Cell renderer: state icon (open, draft, merged, closed), number, title, `head → base`, label chips, CI icon
  (success, failure, pending), review decision, avatars, relative date.
- Tests: query building for every filter field; DTO parsing from a fixture (draft, merged, failing CI); view model
  paging and refresh.

## P2: pull request tab

Done. Also pulled in from P5: submitting a review without line comments (Approve, Request Changes, with the
comment box's text as the summary). Left out, for later: the issue tab's "Pull requests" section, check
durations, and the allowed merge methods (P3 needs them). `#N` links in issue and PR text now ask GitHub whether
N is an issue or a pull request and open the matching tab.

- `PullRequestVirtualFile` / `PullRequestFiles` / provider, one tab per PR (same pattern as issues, with a
  `GHInPlace.PullRequest` editor type ID and its own tab title provider).
- `pullRequests/pullRequestDetail.graphql`: body, `viewerCanUpdate`, `mergeable`, `mergeStateStatus`, the
  repository's allowed merge methods, `reviewRequests`, `latestReviews`, `closingIssuesReferences`, and a paged
  timeline: comments, reviews (state and body), review requests, commits pushed, force pushes, head ref deleted,
  merged, closed / reopened, labels, assignments, ready for review / converted to draft, cross-references.
- Panel: header (title, state, `head → base`, author, created), description, timeline, comment box (the existing
  `CommentComposer`, generalized), sidebar (reviewers with their state, assignees, labels, milestone, linked
  issues that open in their issue tab).
- **Checks:** a section listing each `CheckRun` (name, status, conclusion, duration, "Details" link) and
  `StatusContext` (context, state, target URL) of the head commit, with a summary line ("2 failing, 5 passing").
- **Merge box (read-only in P2):** "Ready to merge", "Merge conflicts", "Checks failing", "Review required",
  "Draft", from `mergeStateStatus` and `reviewDecision`.
- The issue tab gets a "Pull requests" section from the issue's linked / closing PRs.
- Tests: detail and timeline parsing from fixtures (merged PR, force push, review states); tab reuse; checks summary.

## P3: actions and checkout

- Mutations: `mergePullRequest` (merge, squash or rebase, editable title and message, expected head SHA so a new
  push in between is refused), `markPullRequestReadyForReview`, `convertPullRequestToDraft`, `requestReviews`
  (users from `assignableUsers`, teams if the owner is an organization), `updatePullRequestBranch`, close /
  reopen, labels / assignees / milestone (reusing the issue mutations, which take any `Labelable` /
  `Assignable`), `deleteRef` for "Delete branch" after merge.
- Merge box becomes active: the method chooser offers only what the repository allows, and remembers the last one.
- **Check out locally:** fetch `refs/pull/N/head`; if the head branch is in the same repository, track it,
  otherwise create `pr/N` (name configurable) from the fetched commit; remember the link so the status bar
  widget shows the PR for that branch (extend `IssueBranches` / `CurrentIssueWidget` to "current issue or PR").
- Actions registered in `plugin.xml` (`GHInPlace.PullRequest.*`), reading `PullRequestDataKeys.PULL_REQUEST`.
- Tests: the variables each mutation sends; merge-method availability; checkout branch naming and the
  same-repo / fork decision (fixtures for both).

## P4: create a pull request

- "New Pull Request" from the list toolbar, the Git branch popup and the status bar widget, opening a tab (not
  a modal dialog) with: base branch picker (default branch first), head branch (current), title and body
  (`MarkdownEditor`), draft toggle, reviewers, labels, assignees, milestone.
- Pre-fill: title from the single commit or the branch name; body from the repository's PR template
  (`.github/pull_request_template.md` and the other locations GitHub reads) plus "Closes #N" when the branch is
  linked to an issue (`IssueBranches`); a list of the commits to be included, and a warning when the branch is not
  pushed or is behind its remote, with a "Push…" button that opens the IDE's push dialog.
- `createPullRequest` mutation, then reviewers and labels; opens the new PR's tab.
- Tests: pre-fill rules (one commit, several, linked issue, template); the mutation variables.

## P5: changes and review

The biggest milestone; it may be split in two (P5a: viewing changes and existing threads, P5b: writing a review).

Progress: the "Files Changed" tab is done (fetch when commits are missing, merge base to head, all commits or one,
the IDE's changes tree and diff viewer), and so are existing threads in the diff (side-by-side and unified,
reply, edit, delete, resolve / unresolve; resolved threads collapsed). Outdated threads are not shown in the IDE
yet. Next: writing line comments into a pending review. Viewed checkmarks are not started.

- **Files:** a "Files" section in the PR tab (an `AsyncChangesBrowserBase` tree of the PR's changes from local git,
  after fetching), with "viewed" checkmarks (`markFileAsViewed` / `unmarkFileAsViewed`). Double-click opens the
  IDE's diff viewer in an editor tab, with next / previous file navigation (`DiffRequestChain`).
- **Commits:** the PR's commits; selecting one shows only its changes.
- **Threads in the diff:** `reviewThreads` (path, line, side LEFT / RIGHT, start line, outdated, resolved,
  comments) shown under their lines through `DiffExtension` + `EditorEmbeddedComponentManager`; outdated threads
  are listed in the Files section instead. Reply, edit, delete, resolve / unresolve.
- **Writing a review:** a "+" gutter icon on changed lines (and a drag over several lines) adds a comment to a
  pending review (`addPullRequestReview` without an event, then `addPullRequestReviewThread`); pending comments
  are marked as such. "Submit Review" (approve, comment, request changes) with a summary body
  (`submitPullRequestReview`), or discard (`deletePullRequestReview`). Single comments outside a review also work.
- Suggested changes (```` ```suggestion ```` blocks) render as a diff in the thread; applying them is a later step.
- Tests: mapping GitHub positions (path, line, side) to diff-viewer lines, including outdated and multi-line
  threads; pending review state; the mutation variables.

## Risks

- **Review UI without `collaborationTools`** is a lot of custom code (thread components in editors, scrolling,
  sizing). Keep the thread component itself plain Swing and test the position mapping separately.
- **`refs/pull/N/head` fetches** need network access and a remote pointing at GitHub; forks' head branches may be
  deleted. Fall back to showing the PR without local files, with a clear message.
- **Search limits:** the search API allows 30 requests a minute. Debounce as for issues.
- **Large PRs:** page `files`, `reviewThreads` and the timeline; don't load diffs until a file is opened.

## Decided

- Our own tool window (above), not changes to the bundled plugin's.
- Actions (P3) before creating PRs (P4).

## Verification

- After each milestone: `./gradlew clean build`, `./gradlew verifyPlugin` (only the known noise).
- Tests use fixtures and `example.invalid`, never live GitHub.
- Manual check in `./gradlew runIde` on a repository you own: list and filter PRs; open one and read checks;
  merge with each allowed method; check out a PR from a fork; create a PR from a branch linked to an issue; review
  with inline comments and submit.
