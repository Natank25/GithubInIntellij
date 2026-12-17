# Plan: pull requests

Pull requests come in five milestones, P1 to P5. Order: P1, P2, then P5 (moved up on 2026-12-11: reviewing
came right after the tab was asked for), then P3 and P4. Each one gets its own branch, must pass
`./gradlew build` and `./gradlew verifyPlugin` (only the known noise), adds tests, and gets a `CHANGELOG.md` entry.
Tick a milestone off in `ROADMAP.md` when it lands. All five were done and checked by hand on 2026-12-17.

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
- **`collaborationTools` for writing reviews (P5b), from 2026-12-12.** The platform's code-review UI library
  (`com.intellij.collaboration.*`, used by the bundled GitHub and GitLab plugins) is `@ApiStatus.Experimental`, which
  is why P5a was built from public platform APIs: `DiffManager` / `DiffRequestChain` for the diff, `DiffExtension`
  to decorate diff viewers, and `EditorEmbeddedComponentManager` for threads inside the diff (not
  `addComponentInlay`, which is experimental). The plugin is never published, so P5b accepts the experimental
  library to avoid writing the gutter controls, line-range selection and in-editor comment sizing ourselves.
  Checked on 2026-12-11: between builds 262.13037 and 263.8311, 2 of 357 public classes in its review packages
  (`ui/codereview/editor`, `diff`, `comment`, `timeline/thread`, `review`) changed signature (internal accessors
  only), none were removed. In 2026.3 about half the library moved to the module
  `intellij.platform.collaborationTools.shared`, same package names. Rules: use only the experimental parts, never
  `@ApiStatus.Internal` ones (such as `viewerReadyFlow` in `diffViewerUtil.kt`); keep the library behind
  `pullrequests/review/` so an IDE update breaks one package; keep our data layer (`ReviewThreads`,
  `ThreadPlacement`, the API) free of its types.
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

In three parts on the `p3` branch: P3a, the actions (mutations, merge box, sidebar edits); P3b, check out and Open
in Worktree; P3c, review mode.

P3a done (2026-12-17, checked in `runIde`): `pullrequests/edit/` and buttons in the tab's
status box. Labels, assignees and milestone go through `updatePullRequest` (one call, like `updateIssue`), not the
`Labelable` / `Assignable` mutations. Reviewers replace the pending requests (`requestReviews` with `union: false`);
teams come from the owner organization and are left out when the token can't read them. Buttons follow the
viewer's `viewerPermission` on the base repository and `viewerCanUpdate`.

P3b done (2026-12-17, checked in `runIde`): `pullrequests/checkout/`. An existing local
branch is fast-forwarded only (`merge --ff-only` when checked out, `fetch . <head>:<branch>` otherwise) and kept as
it is, with a warning, when it has commits of its own. Branch-to-PR links are app-level (`PullRequestBranchLinks`)
so a worktree's window knows its PR; the status bar widget shows "PR #N". The fork branch pattern is on the
Issues settings page. Not done yet: "Delete this worktree after submitting".

P3c done (2026-12-17, checked in `runIde`): `ReviewMode` in `pullrequests/review/`. The
library has `showCodeReview` only for diff viewers, so review mode assembles its parts on a plain `EditorEx`:
`CodeReviewEditorGutterControlsRenderer.render` and `renderInlays`, with `ReviewDiffModel` (which got a
`mappingChanges` flow to re-map lines after edits). Line mapping is our own `LocalEdits`, fed by
`ReviewInEditorUtil.trackDocumentDiffSync` against the head's content, so it is tested without the library. The
pull request is the one `IssueBranches.currentIssue` finds (branches made by Check Out / Open in Worktree, or named
`pr/N`), not any branch whose upstream is a PR head. On by default, remembered per project. The library's review
toolbar (`showReviewToolbar`) is left out: it needs a `CodeReviewInEditorViewModel`, and the status bar widget does
the switching.

- Mutations: `mergePullRequest` (merge, squash or rebase, editable title and message, expected head SHA so a new
  push in between is refused), `markPullRequestReadyForReview`, `convertPullRequestToDraft`, `requestReviews`
  (users from `assignableUsers`, teams if the owner is an organization), `updatePullRequestBranch`, close /
  reopen, labels / assignees / milestone (reusing the issue mutations, which take any `Labelable` /
  `Assignable`), `deleteRef` for "Delete branch" after merge.
- Merge box becomes active: the method chooser offers only what the repository allows, and remembers the last one.
- **Check out locally:** fetch `refs/pull/N/head`; if the head branch is in the same repository, track it,
  otherwise create `pr/N` (name configurable) from the fetched commit; remember the link so the status bar
  widget shows the PR for that branch (extend `IssueBranches` / `CurrentIssueWidget` to "current issue or PR").
- **Open in Worktree** (added 2026-12-12): in the pull request list's context menu and the PR tab, like the
  bundled plugin's "Open in Worktree" (`Github.PullRequest.OpenInWorktree`): fetch the PR's head branch, create a
  Git worktree with a local branch for it, and open that worktree as a new project window, where review mode
  (below) can start. Same behavior, own code: the bundled action and the Git4Idea helpers it calls
  (`GitRemoteBranchesUtil.fetchAndCheckoutInNewWorktree`, `GitWorkingTreesService`, `createHostedGitRepositoryRemote`)
  are all `@ApiStatus.Internal`. Steps, through `GitRunner` like `PullRequestChangesLoader`: fetch the head
  (`refs/pull/N/head` for forks, the branch itself in the same repository); `git worktree add -b <branch> <dir>
  <head>`, the branch tracking the remote one when the head is in the same repository and named like checkout's
  (`pr/N` for forks) otherwise, reusing a local branch that already tracks it; the directory under the IDE's
  system folder in `reviewWorktrees/` (`PathManager.getSystemDir()`), as the bundled plugin does; then open it
  with the platform's public project-opening API. If a worktree for that branch exists, just open it. Hidden
  when the repository's Git is too old for worktrees (checked from `git --version`, not Git4Idea's internal
  check). Later, as in the bundled plugin's submit popup: "Delete this worktree after submitting" when the
  project is such a worktree.
- **Review mode in the editor** (added 2026-12-12): when the checked-out branch is a PR's head, an on/off switch
  (status bar widget and an action) shows the review in normal editor tabs, like the bundled plugin's review mode:
  threads, the gutter "+" and the comment toggle on the files the PR changed. Our own, on `collaborationTools`:
  `editor.showCodeReview(model, renderer)` with the P5 pieces (`ReviewDiffModel`, `ReviewInlayComponents`,
  `ReviewThreads`), lines on the head (RIGHT) side, kept in place while the file is edited with
  `ReviewInEditorUtil.trackDocumentDiffSync` against the PR's head content, and the library's review toolbar
  (`ReviewInEditorUtil.showReviewToolbar`) if its members pass the verifier. Commentable lines come from the PR's
  diff, not from local edits; no "+" on lines changed locally. Not the bundled plugin's own review mode: its
  service is internal, and its toggle action (`Github.Pull.Request.Review.In.Editor.Toggle`) needs its GitHub
  account and keeps the review in its own UI.
- Actions registered in `plugin.xml` (`GHInPlace.PullRequest.*`), reading `PullRequestDataKeys.PULL_REQUEST`.
- Tests: the variables each mutation sends; merge-method availability; review mode's line mapping with local
  edits (head content vs. document); worktree commands, directory and branch reuse (fake `GitRunner`); checkout
  branch naming and the
  same-repo / fork decision (fixtures for both).

## P4: create a pull request

Done (2026-12-17, checked in `runIde`): `pullrequests/create/`. Templates
come from GitHub's `pullRequestTemplates` (all the places GitHub reads); with several, a picker. The head is the
checked-out branch's upstream: a branch that isn't pushed can't be proposed, the "Push…" link opens `Vcs.Push`.
The branch is not linked to the new pull request (`PullRequestBranchLinks`), so the status bar keeps showing its
issue. Reviewers, labels, assignees and milestone are set after `createPullRequest`, which doesn't take them; if
that fails, the pull request still opens and a notification says what is missing.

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
reply, edit, delete, resolve / unresolve). P5b's first part is done on `collaborationTools` (2026-12-12): the
diff uses `showCodeReview` with our `ReviewDiffModel` and the library's comment and thread components (resolved
threads hidden until the gutter toggle shows them, like the bundled plugin); the gutter "+" (and a drag for a
range) opens a comment that starts a pending review, joins it, or is a single comment; pending comments are
tagged; "Submit Review…" in Files Changed submits (Approve, Request Changes, Comment, with a summary) or discards
it, and the PR tab's Approve / Request Changes submit the pending review too. The library's
`CodeReviewSubmitPopupHandler` is `@ApiStatus.Internal`, so the submit popup is our own `JBPopup` with the
library's comment field. Commentable lines are the diff's hunks (changes plus 3 context lines), computed locally;
comments are only offered in the all-commits view. Checked by hand in `runIde` on 2026-12-12. The rest
of P5b is done (2026-12-17, checked in `runIde`): "viewed" checkmarks (the tree's renderer wrapped to
add "Viewed" and the open conversations; "Mark as Viewed" / "Mark as Not Viewed" in the tree's context menu,
shown at once and put back if GitHub refuses), outdated conversations (a panel under the files, with the end of
each thread's diff hunk and the same thread component as in the diff), and suggested changes (each
```` ```suggestion ```` block shown as a diff: the commented lines from the thread's hunk removed, the suggestion
added). Applying one came with the follow-ups (P6).

- **Files:** a "Files" section in the PR tab (an `AsyncChangesBrowserBase` tree of the PR's changes from local git,
  after fetching), with "viewed" checkmarks (`markFileAsViewed` / `unmarkFileAsViewed`). Double-click opens the
  IDE's diff viewer in an editor tab, with next / previous file navigation (`DiffRequestChain`).
- **Commits:** the PR's commits; selecting one shows only its changes.
- **Threads in the diff:** `reviewThreads` (path, line, side LEFT / RIGHT, start line, outdated, resolved,
  comments) shown under their lines through `DiffExtension` + `EditorEmbeddedComponentManager`; outdated threads
  are listed in the Files section instead. Reply, edit, delete, resolve / unresolve.
- **On `collaborationTools` (P5b).** First step: add the library to the build (the
  `intellij.platform.collaborationTools` and `.shared` modules in `build.gradle.kts`, and whatever `plugin.xml`
  needs so they load at runtime; check that `runIde` and `verifyPlugin` agree), then move the existing thread
  display onto it: `showCodeReview(...)` / `controlInlaysIn(...)` on the diff viewer with our own
  `CodeReviewEditorModel` / `CodeReviewInlayModel` / `DiffMapped` implementations fed by `ReviewThreads` and
  `ThreadPlacement`, and the library's comment and thread components in place of `ReviewThreadView`. This likely
  replaces `ReviewDiffExtension`'s `EditorEmbeddedComponentManager` code instead of extending it. Keep the existing
  behavior (side-by-side and unified, reply, edit, delete, resolve, resolved threads collapsed) before adding
  anything new.
- **Writing a review:** a "+" gutter icon on changed lines (and a drag over several lines), from
  `CodeReviewEditorGutterControlsRenderer` / `CodeReviewEditorGutterControlsModel`, adds a comment to a
  pending review (`addPullRequestReview` without an event, then `addPullRequestReviewThread`); pending comments
  are marked as such. "Submit Review" (approve, comment, request changes) with a summary body
  (`submitPullRequestReview`), or discard (`deletePullRequestReview`). Single comments outside a review also work.
- Suggested changes (```` ```suggestion ```` blocks) render as a diff in the thread; applying them came in P6.
- Tests: mapping GitHub positions (path, line, side) to diff-viewer lines, including outdated and multi-line
  threads; pending review state; the mutation variables.

## P6: follow-ups (2026-12-17)

- **Apply Suggestion** on a review comment with exactly one suggestion, on a head-side thread that isn't
  outdated (`SuggestedChanges.suggestion`, `SuggestionApplier`). Like the bundled plugin, it changes the local file
  (one undoable command, then the file opens there) rather than committing on GitHub; only on the pull request's
  checked-out branch. The commented lines (from the thread's hunk) are looked for at the thread's lines, else at
  the nearest place that reads the same (`SuggestedChanges.locate`), so local edits that moved them are fine;
  if they changed, nothing is replaced and a notification says so.
- **"Delete this worktree after submitting"** in the submit popup, only in the window of a worktree the plugin
  made (`Worktrees.isReviewWorktree`). After a successful submit, the app-level `WorktreeRemoval` checks
  `git status --porcelain` (uncommitted changes keep the worktree), finds the main tree from
  `git rev-parse --git-common-dir`, closes the window and runs `git worktree remove` (never `--force`), then drops
  it from the recent projects. The choice is remembered.
- **Review drop-down in the editor**: the library's toolbar group (`CodeReviewInEditorToolbarActionGroup`) is
  internal, so `ReviewEditorToolbar` is our own group through the public `iw.actionProvider` extension point (the
  editor's top-right widget): open the pull request, reload comments, unresolved or all conversations
  (`ReviewMode.showResolved`, fed to `ReviewDiffModel`, which then drops the gutter's per-thread toggles), turn
  review mode off. Shown on the pull request's changed files while review mode is on. The library's "update
  branch" entry has no counterpart here.

## Risks

- **`collaborationTools` is experimental** and can change in any IDE release. Its stability was checked over one
  release only (2026.2 to 2026.3). On each IDE upgrade, run `verifyPlugin` and open a review in `runIde`; if a
  release breaks it badly, the fallback is the P5a approach (public APIs, our own components). Test the position
  mapping and review state without the library, so they survive either way.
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
