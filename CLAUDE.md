# GH InPlace (repository: GithubInJetbrains)

An IntelliJ Platform plugin that brings a fuller GitHub integration to JetBrains IDEs, going beyond the bundled
GitHub plugin:

- **Pull requests:** full review workflow, checks/CI status, merge options, reviewers, labels, drafts
- **Issues:** browse, filter, create, edit, comment, link to branches and commits, track
- **GitHub Projects (v2):** boards and tables, item fields, status changes from the IDE
- **Notifications:** the GitHub inbox in a tool window, with an unread dot (plan: `docs/plans/notifications.md`)
- **Actions:** workflow runs of the current branch, jobs, logs, re-run and cancel (plan: `docs/plans/actions.md`)
- **My Work:** review requests, my pull requests and my assigned issues across repositories (plan: `docs/plans/my-work.md`)
- **CI annotations:** check runs' errors and warnings on their lines in the editor (plan: `docs/plans/ci-annotations.md`)
- **Releases:** browse them, draft one with generated notes (plan: `docs/plans/releases.md`)
- More later (Discussions)

The plugin is for the owner's personal use: **never publish it to JetBrains Marketplace** (no `publishPlugin`, no
Marketplace upload; the template's Marketplace release workflow was deleted on purpose, don't restore it). Releases
go to GitHub Releases only, as a ZIP (see "Releasing" below). Its display name is "GH InPlace"; Marketplace
rules forbid "JetBrains" in plugin names, and `verifyPlugin` enforces them.

Issues management was built in milestones M0 to M4 and is complete: M0 (plumbing), M1 (the "GitHub Issues"
tool window: list, filters, search), M2 (issue view in an editor tab with comments), M3 (create, edit,
close/reopen) and M4 (branches and commits: create a branch from an issue, the current branch's issue in the status
bar, "Closes #N" and `#` completion in commit messages, `#N` links in the Git log, Settings > Tools > GH InPlace >
Issues). Pull requests, in milestones P1 to P5 planned in
`docs/plans/pull-requests.md`, are done: the "GitHub Pull Requests" tool window (P1), the pull request tab (P2),
actions, check out, worktrees and review mode (P3), creating a pull request (P4) and code review (P5). GitHub
Projects, in milestones G1 to G6 planned in `docs/plans/projects.md`, are done: every field's values (G1), the
table (G2), GitHub's saved views (G3), editing values (G4), adding and removing items (G5) and reordering (G6).
`ROADMAP.md` lists what comes
after, in order. Keep both current when a milestone lands or the order changes.

## Commands

Run everything through the Gradle wrapper. The IDE dependency is cached in `.intellijPlatform/` and `~/.gradle`.

| Task | Command |
|---|---|
| Compile and run all checks | `./gradlew build` |
| Run tests | `./gradlew test` |
| Run one test class | `./gradlew test --tests 'io.github.natank25.PluginSmokeTest'` |
| Plugin compatibility check (slow, ~2 min) | `./gradlew verifyPlugin` (must report "Compatible" with no internal API usage; see below for known noise) |
| Build the distributable ZIP | `./gradlew buildPlugin` (output in `build/distributions/`) |
| Launch a sandbox IDE with the plugin | `./gradlew runIde` (interactive; only when the user asks) |

Test results: `build/test-results/test/*.xml`; HTML report: `build/reports/tests/test/index.html`.

Gradle has once reported `compileKotlin` UP-TO-DATE right after source edits, hiding compile errors. If a
result looks too good, run `./gradlew compileKotlin --rerun`, and finish milestones with `./gradlew clean build`.

Before you say a change is done, run `./gradlew build`. It must pass, and new behavior should have a test.

## Stack

- Kotlin 2.4 (JVM), Gradle 9 with Kotlin DSL, configuration cache on
- IntelliJ Platform Gradle Plugin 2.x; target platform `intellijIdea("2026.3.1")` in `build.gradle.kts`
- Dependency versions live in `gradle/libs.versions.toml`; plugin versions live in `settings.gradle.kts`
- Tests: JUnit 4 with the IntelliJ test framework (`BasePlatformTestCase`, a headless IDE)
- CI: `.github/workflows/build.yml` (build, test, verifyPlugin) runs on GitHub for pushes to `main` and for pull
  requests; still run `./gradlew build` locally before pushing

## Layout

```
src/main/kotlin/io/github/natank25/   production code, package io.github.natank25
src/main/resources/META-INF/plugin.xml   plugin manifest: extensions, actions, services, dependencies
src/main/resources/messages/MyMessageBundle.properties   all user-facing strings
src/test/kotlin/io/github/natank25/   tests
```

Packages:

- `api/`: our GitHub GraphQL client (`GitHubGraphQLClient`), a REST client for what GraphQL lacks
  (`GitHubRestClient`, through `HttpExecutor.send`: the JDK's `HttpClient` with the IDE's proxy and certificates,
  since `HttpRequests` can't send PATCH), errors (`GitHubApiError`, statuses mapped in `HttpErrors`), wire DTOs and the plain models
  in `api/model/`. Queries are `.graphql` files in `src/main/resources/graphql/`, loaded by name through
  `GraphQLQueries` (supports `#import "fragments/x.graphql"`). No IntelliJ UI or bundled-GitHub-plugin types here.
- `auth/`: where tokens come from: `GitHubTokenStore` (PasswordSafe), then the `gh` CLI (`GhCliTokenProvider`),
  combined in `GitHubAuthService`.
- `repo/`: `GitHubRepoContext`, the project's GitHub repositories (from the IDE's GitHub plugin) and the selected one.
- `issues/`: `IssuesRepository`, the single entry point for issue reads and writes; publishes
  `IssuesChangedListener.TOPIC` after changes.
- `search/`: what the issue and pull request lists share. `SearchListViewModel` (StateFlow state, debounced
  reloads, paging), `SearchListPanel` (toolbar, repository picker, filter bar, list, footer, empty and error
  states; subclasses call `start()`), `SearchQualifiers` (`PersonFilter`, `MilestoneFilter`, `SearchSort`, quoting),
  `FilterCombo` / `FilterChoices` (filter drop-downs).
- `issues/list/`: the issues tool window. `IssueFilter` + `SearchQueryBuilder` (filter to GitHub search syntax),
  `SavedFilters` (named filters and the list's start filter; no Swing), `SavedFilterCodec`, `SavedFiltersService`
  (app-level storage),
  `IssueListViewModel`, and the Swing parts: `IssueListPanel`, `IssueFilterBar`, `IssueCellRenderer`,
  `IssueActions` (actions read the selected issue from `IssueDataKeys.ISSUE`).
- `issues/detail/`: one issue per editor tab. `IssueVirtualFile` (get it from the `IssueFiles` service so each
  issue has one tab; open with `IssueEditorOpener`), `IssueFileEditorProvider`, `IssueDetailViewModel`,
  `IssueDetailPanel` (by repository and number, with a compact layout; ticks task checkboxes through `TaskLists`;
  parent, sub-issues and dependencies from `api/IssueRelationsApi`, read apart from the issue since older servers
  lack them), `TimelineViews`, `CommentComposer`.
- `issues/graph/`: the issue hierarchy and graph tab (plan: `docs/plans/issue-graph.md`), one per repository
  (`IssueGraphFiles`, `IssueGraphEditorProvider`, opened with `IssueGraphOpener` or `GHInPlace.Issue.ShowGraph`).
  `IssueGraph` (nodes and relations), `IssueGraphLayout` (an organisation chart: hierarchies as blocks, other blocking relations as curves) and `IssueGraphViewModel` have no
  Swing; `IssueHierarchyTree`, `IssueGraphCanvas` (painted, zoom and pan) and `IssueGraphPanel` are the UI. Data
  from `IssueRelationsApi.issuesWithRelations`.
- `issues/current/`: the "Current Issue" tool window: `CurrentIssuePanel` (follows `IssueBranches.currentIssue`, shows
  `IssueDetailPanel` in its compact layout, links an issue to the branch), `CurrentIssueToolWindowFactory` (sliding
  the first time), `issues/notes/IssueNotes` (the user's own notes per issue, app-level, local only) and `ShowCurrentIssueAction` (`GHInPlace.Issue.ShowCurrent`). The status bar widget opens it.
- `issues/edit/`: `IssueFormModel` (new-issue form state: templates, validation, draft), `CreateIssueDialog`,
  and the registered actions `GHInPlace.Issue.Create`, `.Close`, `.CloseNotPlanned`, `.Reopen` (they read
  `IssueDataKeys.ISSUE` / `IssueDataKeys.REPO`, which the list and the issue view provide).
- `issues/vcs/`: branches and commits. `BranchNaming` (pattern to branch name and back), `IssueBranches` (which
  issue the checked-out branch belongs to; remembered links, then the name pattern), `CreateBranchForIssueAction`
  + `CreateBranchDialog` (name and base: current commit, branch or commit, see `BranchBase`; Git4Idea `GitBrancher`,
  then GitHub's `createLinkedBranch`), `CurrentIssueWidget` (status bar),
  `CommitMessageSupport` ("Closes #N" provider, `#` completion from a prefetched snapshot, since completion must
  not wait for the network), `IssueLinksStartupActivity` (offers once to route `#N` through the `JBProtocolCommand`
  to the issue or pull request tab, and migrates the earlier browser link).
- `pullrequests/`: `PullRequestsRepository` (API in `api/PullRequestsApi`; labels and users come from
  `IssuesRepository`), `PullRequestsChangedListener.TOPIC`.
- `pullrequests/list/`: the "GitHub Pull Requests" tool window: `PullRequestFilter` + `PullRequestQueryBuilder`,
  `PullRequestListViewModel`, `PullRequestListPanel`, `PullRequestFilterBar`, `PullRequestCellRenderer`, actions
  reading `PullRequestDataKeys.PULL_REQUEST`. Double-click opens the pull request's tab.
- `pullrequests/detail/`: one pull request per editor tab, like issues: `PullRequestVirtualFile` (from the
  `PullRequestFiles` service; open with `PullRequestEditorOpener`), `PullRequestFileEditorProvider`,
  `PullRequestDetailViewModel`, `PullRequestDetailPanel` (reuses the issue view's `TimelineViews` and
  `CommentComposer`; the stack and merge queue from `api/PullRequestExtrasApi`, read after the pull request since
  older servers lack them), `PullRequestStatus` (merge, merge queue and checks lines), `NumberLinks` (`#N` to the
  issue or PR tab).
  Pull request events are `TimelineItem` subtypes, parsed in `api/PullRequestDetailDtos`.
- `pullrequests/edit/`: changing a pull request: `PullRequestOptions` (`MergeOptions`: allowed methods, the
  remembered one, default titles; `PullRequestAvailability`: which buttons the tab shows, from permissions and
  state), `MergeDialog`, `PullRequestOperations` (merge, update and delete branch, background changes with a
  failure notification; shared by the tab and the actions) and the registered actions `GHInPlace.PullRequest.Merge`,
  `.MarkReady`, `.ConvertToDraft`, `.Close`, `.Reopen`.
- `pullrequests/checkout/`: "Check Out" and "Open in Worktree" (actions `GHInPlace.PullRequest.Checkout`,
  `.OpenInWorktree`, in `pullrequests/edit/`). `CheckoutPlans` (what to fetch, which local branch: the head's
  own name tracking the remote for a same-repository branch, `pr/N` from `refs/pull/N/head` for a fork),
  `Worktrees` (porcelain list, `add` arguments, `reviewWorktrees/` under the system folder, Git version check),
  `CheckoutSteps` (the git steps through `GitRunner`), `PullRequestCheckout` (runs them; checkout itself through
  `GitBrancher`; opens worktrees with `ProjectUtil.openOrImport`), `PullRequestBranchLinks` (app-level: branch to
  pull request, so `IssueBranches.currentIssue` and the status bar widget know it, in worktree windows too).
- `pullrequests/create/`: "New Pull Request" (`GHInPlace.PullRequest.Create`, in the list toolbar, the Git
  branch popup and the Git menu), a tab: `NewPullRequestFile` (virtual file per repository, provider, editor,
  action), `NewPullRequestPanel`, `PullRequestPrefill` (`PullRequestPrefill` title and body rules, `PullRequestText`
  re-filling only untouched text, `BranchGitOutput` git output parsing, `HeadState` warnings and the head name,
  `owner:branch` for forks; `StackedBase`: the open pull request the branch sits on, offered as the base).
- `pullrequests/review/`: code review. `PullRequestChangesLoader` (fetch `refs/pull/N/head` and the base branch
  when their commits are missing, merge base, diff; git behind the `GitRunner` interface so it is tested with a
  fake, `GitCliRunner` in production), `PullRequestFilesPanel` (the "Files Changed" tab: commit picker and the
  platform's `SimpleAsyncChangesBrowser`, whose renderer it wraps to add "Viewed" and open conversations; the
  diffs it opens carry a `ReviewDiffInfo`), `ReviewThreads` (threads per PR, shared by open diffs, the viewer's
  pending review, viewed files and the comments being written; reloads after changes), `OutdatedThreadsPanel`
  (conversations the diff can't place, under the files, with their diff hunk), `SuggestedChanges`
  (```` ```suggestion ```` blocks to a diff block, from the thread's hunk), `ReviewMode` (review mode: the
  pull request of the checked-out branch, its review in normal editors through the library's gutter renderer and
  `renderInlays`; `LocalEdits` maps head lines to the edited document from `ReviewInEditorUtil.trackDocumentDiffSync`)
  and `ReviewModeUi` (`ToggleReviewModeAction`, the "Review: On/Off" status bar widget, the startup activity), `ThreadPlacement` (thread to side
  and line), `ReviewDiffExtension` (a `diff.DiffExtension` calling `collaborationTools`' `showCodeReview` for
  side-by-side and unified viewers), `ReviewDiffModel` (one editor's
  threads, new comments, gutter "+" and toggle; `CommentableLines` is which lines GitHub accepts comments on),
  `ReviewInlayComponents` (thread and new-comment components from `collaborationTools`), `SubmitReviewPopup`
  (submit or discard the review; our own `JBPopup`, since the library's popup handler is internal; in a review
  worktree, "Delete this worktree after submitting" through `checkout/WorktreeRemoval`), `SuggestionApplier` (a
  comment's suggested change to the local file, `SuggestedChanges.locate` finding the lines), `ReviewEditorToolbar`
  (review mode's "Review" drop-down in the editor's top-right widget, through `iw.actionProvider`, since the
  library's group is internal).
- `pullrequests/blame/`: pull requests in Git blame (plan: `docs/plans/blame-pull-requests.md`).
  `CommitPullRequestsLoader` (commits to pull requests in batches of 25 through `api/CommitPullRequestsApi`,
  cached; `CommitSubjects` for merge and squash subjects; no Swing), `BlamePullRequests` (project: the file's
  repository, fills columns, redraws the gutter), `PullRequestBlameColumn` (the `vcsAnnotationGutterColumnProvider`
  column and the `vcsAnnotationGutterActionProvider` menu action).
- `projects/`: GitHub Projects (v2). `ProjectsRepository` (projects, every field, items with every field's
  value, setting or clearing a value; remembers the board's project and field). Models in `api/model/Projects`:
  `ProjectField` (text, number, date, single and multi select, iteration, and GitHub's own fields as `BuiltIn`),
  `FieldValue`, `ProjectItem.values` by field id), API in `api/ProjectsApi` (needs the `read:project` / `project` token
  scopes; GitHub's `INSUFFICIENT_SCOPES` becomes `GitHubApiError.MissingScopes`).
- `projects/board/`: the board in an editor tab (`ProjectBoardFiles`, `ProjectBoardEditorProvider`, opened by
  `GHInPlace.Project.OpenBoard`), `ProjectBoardViewModel` (GitHub's views: each view's saved and changed
  `ViewSettings`, items per filter, Save and Discard; optimistic item changes rolled back on failure),
  `ProjectViews` (`ViewSettings`, `LocalViewSettings` for what GitHub can't store, what Save sends),
  `ProjectBoardPanel` (Swing: view tabs, filter, drag and drop, "Move to" menu), `BoardCardRenderer`, and the
  table layout: `ProjectTable` (columns, cell texts, sorting, grouping; no Swing) and `ProjectTableView`
  (`TableView` with group rows, header menu and sorting, widths remembered per project). Editing values:
  `FieldEditing` (what can be edited, parsing typed numbers and dates; no Swing), `FieldEditorPopups` (the editors,
  shared by the table and `ItemDetailsPanel`, the board's panel for the selected card). Adding items:
  `ItemSearch` (search queries, candidate order; no Swing), `AddItemPopups` (the tab's "Add Item": draft dialog,
  issue and pull request search), and `projects/AddToProjectAction` (`GHInPlace.Project.AddItem`, publishes
  `ProjectItemsChangedListener.TOPIC`). Reordering: `ProjectOrder` (a drop's `afterId`, the project's order after
  a move; no Swing), used by the board's columns and the table's rows when the view has no sort.
- `mywork/`: the "GitHub My Work" tool window (plan: `docs/plans/my-work.md`): `MyWorkApi` (in `api/`, three
  searches in one request; models `WorkItem`, `WorkSection`, `MyWork` in `api/model/MyWork`), `MyWorkViewModel`,
  `MyWorkPanel` (a tree of sections; menus and data keys of the issue and pull request lists),
  `MyWorkToolWindowFactory`.
- `actions/`: the "GitHub Actions" tool window. `ActionsApi` (in `api/`, REST; models in `api/model/Actions`,
  `RunState` from status and conclusion), `ActionsViewModel` (branch or all branches, selected run's jobs, reads
  every 10 s while something runs, else every minute; re-run, cancel), `JobLogs` (log text cleaned), `ActionsPanel`
  and `ActionsToolWindowFactory`; running a workflow by hand: `WorkflowInputs` (a workflow file's
  `workflow_dispatch` inputs, read with the IDE's bundled SnakeYAML) and `RunWorkflowDialog`. `GitHubRestClient` follows redirects itself so a log's redirect to another host
  gets no token. The run details are tabs: Jobs (the tree), Timeline and Graph; the view model also reads the
  selected run's workflow file at its commit (`WorkflowFileState`, cached by path and sha).
- `actions/logs/`: a job's log folded by step (issue #27). `JobLogSections` (no Swing: the raw log's lines to steps
  by their timestamps and the steps' times, a header line per step, `##[group]` blocks, errors and warnings),
  `JobLogView` (a read-only `EditorEx` viewer: folds, gutter icons, colors; released with its parent `Disposable`),
  `JobLogStore` (project: job and log read together, finished jobs' kept), and the tab (`JobLogFiles`,
  `JobLogEditorProvider`, opened by `JobLogOpener` or `JobLogs.open`). The Actions window shows the selected job's
  log beside the jobs tree.
- `actions/artifacts/`: a run's artifacts (issue #26), the "Artifacts" tab (the view model reads them with the jobs).
  `ArtifactZips` (no Swing: target paths, extraction refusing entries outside the folder), `ArtifactDownloads` (the
  dialog, folder per repository in `settings/ArtifactSettings`, a `Task.Backgroundable` with progress). The ZIP's
  address is GitHub's redirect to blob storage: `GitHubRestClient.download` asks for it with the token, then
  `HttpExecutor.download` streams it to a file without the token.
- `actions/graphs/`: a run's timeline and job graph (issue #12). No Swing: `RunTimeline` (a job's wait for a runner,
  `createdAt` to `startedAt`, apart from its work; steps; ticks), `WorkflowJobs` (a workflow file's `jobs:` and
  `needs:`), `JobGraph` (`JobMatching`: API job names to the file's jobs, matrix legs and `caller / inner` as one
  group; layers by needs; the critical path), `JobGraphLayout`. Swing: `TimelineView` (a painted Gantt chart) and
  `JobGraphCanvas` (cards and curves, zoom and pan through `ui/ZoomPan`).
- `actions/trends/`: one workflow's trends in an editor tab, "Trends: Build" (`WorkflowTrendsFiles`,
  `WorkflowTrendsEditorProvider`, opened by "Show Workflow Trends" on a run). No Swing: `TrendsViewModel` (the
  workflow's last completed runs, then every attempt's jobs, at most four reads at a time, newest first; finished
  runs' jobs in the app-level `FinishedJobsService` cache), `TrendSeries` (run and job durations, the median),
  `JobReliability` (failure rate, flaky: failed and passed on one commit). Swing: `TrendChart`, `ReliabilityStrip`,
  `WorkflowTrendsPanel`. A click on a run selects it in the Actions window through `actions/ActionsNavigator`.
- `checks/`: CI annotations in the editor (plan: `docs/plans/ci-annotations.md`). `ChecksApi` (in `api/`, REST;
  models in `api/model/Checks`), `CiAnnotationsLoader` (which commit: checked-out, else upstream; finished check
  runs' annotations read once; no Swing), `CiAnnotationsService` (project: follows the selected repository and Git,
  polls while checks run, the commit's text of annotated files through `git cat-file`), `CiLines` (commit lines to
  document lines with the platform's `ComparisonManager` and review's `LocalEdits`), `CiAnnotator` (an
  `ExternalAnnotator` for `Language.ANY`, registered with `language=""`; Alt+Enter fixes), settings in
  `settings/CiAnnotationsSettings`. Job logs open through `actions/JobLogs.open`.
- `releases/`: the "GitHub Releases" tool window (plan: `docs/plans/releases.md`). `ReleasesApi` (in `api/`, REST;
  models in `api/model/Releases`), `ReleaseVersions` (latest release, next tag; no Swing), `ReleasesViewModel`,
  `ReleasesPanel`, `DraftReleaseDialog` (modeless; GitHub's generated notes), `ReleasesToolWindowFactory`.
- `notifications/`: the "GitHub Notifications" tool window. `NotificationsApi` (in `api/`, REST),
  `NotificationsViewModel` (filters, polling with `If-Modified-Since`, read / done / unsubscribe / all read, local
  changes kept over older answers; with the threads, their issues' and pull requests' states and last timeline
  events through `api/SubjectsApi`, 25 per GraphQL request without comment text, read again only for changed
  threads; expanded threads: `expand` reads one thread with its text (`SubjectsApi.thread`, query
  `notifications/thread`, fragments in `fragments/threadEvents.graphql`) or a CI notification's run (`CiRuns`: from
  its title, since GitHub gives it no address), marks it read, keeps the last read it had for the divider and keeps
  it listed while expanded; `reveal` shows threads past the repository filter). GitHub's `reason` is why the user
  follows a thread, not what happened: `ThreadActivity` (no Swing) says what happened (the summary of new events
  since `last_read_at`, the viewer's own left out) and gives an expanded thread's rows. `NotificationIcons` (the
  subject in its state, a reason's badge from `icons/badges/` cut into the corner, events' icons; the popups use it
  too), `GitHubNotificationsService` (runs it from startup on the selected repository's
  server; feeds `NewNotifications` to the app-level `NotificationPopups`: balloons and desktop notifications for
  new ones, settings in `settings/GitHubNotificationsSettings`; `reveal` requests from popups, taken by the panel
  once it lists them), `NotificationOpener`, `NotificationsPanel` (a `Tree` rebuilt from the state, expansion kept
  by the view model; rows of variable height for excerpts), `NotificationsToolWindowFactory` and
  `NotificationsStartupActivity` (unread dot on the tool window button; skipped in tests).
- `ui/`: shared UI: `plainForSwing` (for GitHub text in labels, menus and tooltips), `ChooserPopups` (checkbox and list popups),
  `ZoomPan` (drag-to-pan and Ctrl+wheel zoom for painted canvases: the issue graph and the job graph),
  `SearchPopup` (a search field over results fetched as the user types), `LiveRefresh` (calls a view model's
  `refreshQuietly` every few minutes while its component shows and the IDE is active; interval in
  `settings/LiveRefreshSettings`; used by `SearchListPanel` and `ProjectBoardPanel`), `MarkdownEditor` (the IDE's Markdown editor with
  preview on an in-memory file, for everything the user types as markdown),
  `notifyFailure`, `AvatarCache`, `LabelChips`, `GHInPlaceIcons` (SVGs in `src/main/resources/icons/`),
  `GitHubApiError.toUserMessage()`, `MarkdownRenderer` + `HtmlSanitizer` (code blocks through a `CodeHighlighter`), `MarkdownPane` (a `JBHtmlPane`),
  `IdeCodeHighlighter`, `ScrollablePanel`.
- `PluginScope`: project coroutine scope; UI gets a `childScope()` that it cancels on dispose.
- `settings/`: Settings > Tools > GH InPlace (host, personal access token, date and time format) and its Issues page
  (`GitHubIssuesSettings`: branch name pattern, link branches on GitHub, "Closes #N").

Keep the UI separate from the API and data layer so the logic can be tested without Swing.

## IntelliJ Platform conventions

- **Register in plugin.xml.** Tool windows, actions, services, settings and listeners only take effect when they
  are declared there. If a feature appears to do nothing, check the registration first.
- **Threading:** don't block the EDT. Do network calls in coroutines (`Dispatchers.IO`); a project-level service
  can receive a `CoroutineScope` in its constructor. Switch to `Dispatchers.EDT` for UI updates. Reading PSI or the
  VFS requires `readAction {}`; writing to them requires `writeAction {}` / `WriteCommandAction`.
- **Services:** `@Service(Service.Level.PROJECT)` light services, obtained with `project.service<T>()`. Don't
  keep a `Project` in static state.
- **Strings:** user-visible text goes in `MyMessageBundle.properties` and is read through `MyMessageBundle.message`.
  Never hardcode it. Messages are `MessageFormat` patterns: in a message with `{0}` parameters write an apostrophe
  as `''`, and pass literal braces such as `{number}` as parameters (`IssueVcsPlatformTest` checks every message).
- **Dates and times:** format them with `DateFormats.texts` (`ui/DateTexts`: locale from the system's
  `LC_TIME`/`LANG`, 12/24-hour from the desktop clock, both overridable in settings), never with
  `DateFormatUtil`: the IDE often runs with an English locale whatever the system uses.
- **UI:** use the Kotlin UI DSL (`com.intellij.ui.dsl.builder.panel {}`) and `JB*` components (`JBList`,
  `JBScrollPane`, ...), and follow the IntelliJ UI guidelines (https://jetbrains.github.io/ui). Use `AllIcons` for
  icons where one fits.
- **Pattern for views:** a plain view model (no Swing, constructor takes a `CoroutineScope` and suspend
  functions/interfaces for data) exposes a `StateFlow`; the Swing panel collects it on `Dispatchers.EDT`. Test the
  view model with plain JUnit, `Dispatchers.Default`, `debounce = Duration.ZERO` and `state.first { ... }`.
- **Subclassing Swing components:** inside a subclass of `JTree`, `JList` or `JComboBox`, call the setters
  (`setCellRenderer(...)`, `setRenderer(...)`, `setShowsRootHandles(...)`). Kotlin compiles `cellRenderer = ...` there
  to a write to the protected Java field of the same name, which the component's UI never notices (the tree then
  kept the platform's renderer and showed `toString()`).
- **Avoid experimental UI APIs** such as the `listCellRenderer {}` DSL; use `ColoredListCellRenderer`. The one
  exception is `collaborationTools` in code review (see below).
- **Disposables:** register listeners and resources with a parent `Disposable` (a service or the tool window
  content) so the plugin can be unloaded without a restart.
- **HTML from GitHub is untrusted.** Swing HTML (JEditorPane, and JLabel with `<html>`) can instantiate Java
  classes from `<object>` tags. Markdown goes through `MarkdownRenderer` (which sanitizes); any other GitHub text
  put into HTML must be escaped with `StringUtil.escapeXmlEntities`. GitHub text shown as a plain label, menu
  item or tooltip goes through `plainForSwing`, because Swing renders text starting with `<html>` as HTML.
  `MarkdownPane.setTrustedHtml` is only for HTML we build ourselves from escaped parts.
- **Markdown input** uses the bundled Markdown plugin's split editor (Editor / Split / Preview), found through
  `FileEditorProviderManager.getProvider("markdown-preview-editor")` because its classes are internal. The IDE puts
  its view buttons in the editor tab header, so `MarkdownEditor` adds its own (and remembers the layout). Its
  preview renders through `Dispatchers.EDT` coroutines without a modality, which wait while a modal dialog is
  open: put a `MarkdownEditor` only in non-modal UI (tabs, tool windows, `IdeModalityType.MODELESS` dialogs). Showing
  GitHub content still goes through `MarkdownRenderer` + `MarkdownPane` (light, sanitized, one per comment).
  Exception: comments written in a diff (new comments, replies, edits, the review summary) use
  `collaborationTools`' comment field, like the bundled GitHub plugin, without a preview.
- **Swing HTML styling:** `MarkdownPane` is the platform's `JBHtmlPane` (public; the rendering of Quick
  Documentation and the bundled GitHub plugin's comments), which styles headings, paragraphs, code, quotes and
  spacing. It adds what that sheet leaves to the look and feel (bold, italics, strikethrough, link color, list
  markers, table borders), which is missing in tests. `JBHtmlPane` needs the application: test it in a
  `BasePlatformTestCase`. Elsewhere, `HTMLEditorKitBuilder.withStyleSheet` replaces the IDE's default sheet instead
  of adding to it. Code blocks are colored by `IdeCodeHighlighter` (the public `HtmlSyntaxHighlighter`; the
  platform's `MarkdownToHtmlConverter` and fence provider are internal), and the sanitizer keeps only
  `<span style="color:#rrggbb">`.
- **Secrets:** tokens go only in `PasswordSafe`. Never log them, write them to files, or put them in persisted state.
- **Bundled GitHub plugin:** we depend on `org.jetbrains.plugins.github`, but only for repository detection
  (`GHHostedRepositoriesManager`, `GHGitRepositoryMapping`, `GHRepositoryCoordinates`, `GithubServerPath`), and only
  in `repo/`. Do not use its account or token classes (`GHAccountManager`, `GHAccountsUtil`, `GHCompatibilityUtil`):
  they are internal API from 2026.3 on, which is why sign-in is our own token plus `gh`. Before using any other class
  from it, check that it is not `@ApiStatus.Internal`, and run `verifyPlugin`.
- **Known verifier noise:** "deprecated/experimental `ToolWindowFactory.*` / `EditorTabTitleProvider.*` /
  `StatusBarWidget.getPresentation(PlatformType)`
  overridden/invoked" comes from bridge
  methods Kotlin generates for the interface's default methods, not from our code. Ignore those, and the
  experimental `com.intellij.collaboration.*` usage below, but treat any other new deprecated, experimental or
  internal usage as something to fix.
- **`collaborationTools` (accepted experimental API):** code review (`pullrequests/review/`) may use the platform's
  code-review UI library `com.intellij.collaboration.*` although it is `@ApiStatus.Experimental`, because the
  plugin is never published (decision and reasons in `docs/plans/pull-requests.md`). Only there: keep it inside
  `pullrequests/review/`, keep its types out of `api/` and the data layer, and never use its
  `@ApiStatus.Internal` members (such as `viewerReadyFlow`, or the whole `CodeReviewSubmitPopupHandler`). The rest of the plugin still avoids experimental APIs.
  In 2026.3 the library is split between the `intellij.platform.collaborationTools` and
  `intellij.platform.collaborationTools.shared` modules.
- **API lookup:** when you are unsure of a platform API, check the sources of the IntelliJ jars in the Gradle cache,
  the IntelliJ Platform SDK docs (https://plugins.jetbrains.com/docs/intellij) and
  https://github.com/JetBrains/intellij-community. Don't guess signatures.

## Testing

- Extend `BasePlatformTestCase` for anything that needs a project, PSI or services. Test method names must
  start with `test` (JUnit 3 style).
- Logic without platform dependencies can use plain JUnit 4 (`@Test`, backtick names), like `GitHubGraphQLClientTest`.
- Test the GitHub API layer with `FakeHttpExecutor` and JSON fixtures in `src/test/resources/fixtures/` (written in
  GitHub's response shape), never against live GitHub.
- See `PluginSmokeTest.kt` for the platform-test template.
- Light platform tests use a `FileEditorManager` that only creates text editors; test `FileEditorProvider`s by
  calling them directly (see `IssueEditorTest`).
- Platform tests that may reach the auth chain must use a fake host such as `example.invalid`, so no real token
  (e.g. from `gh` on the developer's machine) is used and nothing goes to the network.

## Git and workflow

- The remote is `origin` on GitHub (`Natank25/GithubInIntellij`); the default branch is `main`.
- Work on a feature branch, push it and open a pull request into `main`; CI checks it, and the owner merges it.
  Never commit or push to `main` directly. A branch that goes nowhere is dropped by deleting it.
- Record user-visible changes under `## [Unreleased]` in `CHANGELOG.md`.
- Don't commit `build/`, `.gradle/`, `.intellijPlatform/` or `.idea/` (all gitignored).

## Releasing

Versions are `MAJOR.MINOR.PATCH` in `gradle.properties` (`0.x` for now); between releases it is the next version
with `-SNAPSHOT`. To release:

1. On a branch, set the version (e.g. `0.2.0`) and add `## [0.2.0] - YYYY-MM-DD` under the empty
   `## [Unreleased]` in `CHANGELOG.md`, keeping that heading. Add the heading by hand: `./gradlew patchChangelog`
   reformats the whole file. Check the notes with `./gradlew getChangelog --no-header`. Open a pull request.
2. After the merge, the Build workflow's "Release draft" job creates a draft release `v0.2.0` with the version's
   changelog section as notes, the plugin ZIP and `updatePlugins.xml` attached (from
   `.github/scripts/update-plugins-xml.sh`). It skips `-SNAPSHOT` versions and published ones.
3. The owner publishes the draft (on GitHub or in the plugin's own "GitHub Releases" tool window), which creates
   the tag.
4. In a pull request, set the next version, e.g. `0.3.0-SNAPSHOT`.

IDEs update the plugin through a custom plugin repository: Settings > Plugins > ⚙ > Manage Plugin Repositories with
`https://github.com/Natank25/GithubInIntellij/releases/latest/download/updatePlugins.xml`, the newest published
release's file. It names the plugin's version and ZIP, so the IDE offers every published release as an update.
