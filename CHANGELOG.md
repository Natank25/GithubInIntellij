<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# GH InPlace Changelog

## [Unreleased]

## [0.2.1] - 2026-12-31

### Added

- GitHub Notifications: the list is a tree. Expanding an issue or pull request shows what happened since you last
  read it (mentions, comments and reviews with their first line, commits, merges, review requests…), with a "last
  read" divider before the events you had already seen; expanding a CI notification shows its run's failed jobs
  (double-click one to see the run in the Actions window). Expanding marks the notification read, and it stays in
  the list while it is expanded.
- "Show" on a notification's popup, and a click on its desktop notification, open the tool window with that
  notification selected and expanded, shown even when the repository filter hides it (with "Clear Filter").
- GitHub Actions: the selected job's log shows beside the jobs, folded by step like on GitHub: each step's line has
  its result and duration, failed steps are open, the others and GitHub's groups folded; errors and warnings are
  colored and marked on the scrollbar. Selecting a step opens it. "Open in Tab" (or a double-click) shows the same
  log in an editor tab, which CI annotations' "Show log" also opens (#27).
- GitHub Actions: an "Artifacts" tab in a run's details lists what it uploaded, with each artifact's size and expiry.
  Download one, several or all (double-click, Enter, the menu or the links): into a folder remembered per
  repository, extracted or kept as a ZIP, in the background, with "Open Folder" when done (#26).

### Changed

- GitHub Notifications: a notification's grey text, and the popup for new activity, say what happened
  ("Mentioned in #205, 3 new commits") instead of GitHub's reason, which only says why you follow the thread; the
  reason stays in the badge and the tooltip.

## [0.2.0] - 2026-12-30

### Added

- GitHub Notifications: each notification's icon shows what it is about in its state now (an issue open, closed or
  not planned; a pull request open, draft, merged or closed; a workflow run's result; a security alert), with a
  badge in its corner for why it came: assigned, review requested, mentioned, team mentioned, a comment, your own,
  a state change, an approval request, a security alert or an invitation. The tooltip says both, and new
  notifications' popups show the same icon.

- GitHub Actions graphs: the selected run's details have a **Timeline** tab (a bar per job split into the wait for a
  runner and the work, its steps under it, the slowest step in bold, a "now" line while it runs) and a **Graph** tab
  (the jobs laid out by their workflow file's `needs:`, a matrix or reusable workflow as one card that expands to its
  legs). Both show the critical path, the chain of jobs that decided how long the run took. "Show Workflow Trends"
  on a run opens a tab with the workflow's last runs: each run's duration and each job's, for the default branch,
  one branch or all, and each job's reliability (how often it failed, flaky when it failed and passed on the same
  commit). Clicking a run there selects it in the GitHub Actions window.

- Pull request tab: the comment box at the bottom can be hidden to a one-line "Write a comment" bar (the
  arrow left of its buttons), keeping what you wrote; the choice is remembered for every pull request tab.

### Fixed

- GitHub Actions: failed runs, jobs and steps have a red icon, and skipped ones a gray one; in the new UI both
  were yellow.
- Notification popups: new activity on a thread already notified (a push to a pull request, a new comment) no
  longer repeats the first popup; it says "New activity" and replaces that thread's balloon if it is still
  showing, also when the thread was read on GitHub in between.

## [0.1.0] - 2026-12-18

### Added

- Issue hierarchy and graph: a tab per repository with a tree of issues and their sub-issues, nested as deep as
  they go, and a graph of every issue's relations, laid out like an organisation chart (sub-issues under their parent, blocking
  relations as dashed red arrows) that can be zoomed, moved and
  narrowed to one issue's relations. Open it from the Issues tool window, an issue's right-click menu, or "Show
  hierarchy and graph" in the issue tab.

- "GitHub Releases" tool window: the repository's releases with their notes; "Draft New Release…" suggests the next
  tag and fills the notes with the pull requests merged since the previous tag; drafts can be published or deleted.

- GitHub Actions: "Run Workflow…" in the tool window starts a workflow by hand (`workflow_dispatch`), on a branch
  you choose, with a form for its inputs (text, checkbox, drop-down for choices) filled with their defaults.

- Pull requests: stacks ("Stacked on #12", "Stacked on this: #15" in the tab, and New Pull Request offers the
  branch of your open pull request that the current branch sits on as the base); "Re-request review" next to
  reviewers who already reviewed; the merge queue ("Add to Merge Queue" instead of Merge where the branch uses one,
  the position in the queue, "Remove from Merge Queue").

- Sub-issues and dependencies in the issue tab and the Current Issue window: the parent issue, sub-issues with
  progress ("1 of 3 done"), "Blocked by" and "Blocking", each opening its tab; add or remove sub-issues and
  blocking issues from a search of the repository's issues.

- "GitHub My Work" tool window: the pull requests waiting for your review, your open pull requests and the issues
  assigned to you, in every repository on the server, with each one's repository, review state and checks.
  Double-click opens the tab; the right-click menu is the issue or pull request list's. Refreshed after changes
  made in the IDE and every few minutes while shown.

- Pull requests in blame: "Annotate with Git Blame" gets a "Pull Request" column with the pull request that brought
  each line in (`#N`, title and state in the tooltip); a click, or "Open Pull Request #N" in the blame's menu,
  opens it in its tab. Merge and squash commits show theirs at once; GitHub is asked for the rest.

- CI failures in the code: the errors, warnings and notices GitHub checks attach to lines (compiler errors, failed
  tests, lint) are shown in the editor on those lines, for the checked-out commit, or its upstream's while it is
  not pushed. Lines moved by local edits follow; annotations on lines changed since go away. Alt+Enter: re-run the
  job, show its log (GitHub Actions checks) or open the check in the browser. Read again on checkout, commit, push
  and fetch, and every 30 seconds while a check runs. Settings > Tools > GH InPlace: turn it off.

- Live refresh: the issue and pull request lists and the project board read GitHub again every 3 minutes while
  they are on screen and the IDE is in front, quietly (no spinner; the pages loaded, the selection and changes on
  their way to GitHub stay). Settings > Tools > GH InPlace: the interval, or 0 for Refresh only.

- GitHub notifications: a popup for each new notification (one summary when more than 3 arrive at once), with
  Open and Mark as Read, also shown on the desktop while the IDE is in the background (when the IDE's system
  notifications are on). Notifications already unread when the IDE starts don't pop up, and several open
  projects show each one once. Settings > Tools > GH InPlace: turn them off, or keep them to review requests,
  mentions, assignments and approvals; the "New GitHub notifications" group can be made sticky or silent under
  Settings > Appearance & Behavior > Notifications.

- Code review: "Apply Suggestion" on a review comment with a suggested change replaces the commented lines in the
  local file (one undo), on the pull request's checked-out branch; it finds the lines even if local edits moved
  them, and refuses if they changed.
- Code review: "Delete this worktree after submitting" in the Submit Review popup of a review worktree's window:
  closes the window and removes the worktree, unless it has uncommitted changes.
- Review mode: a "Review" drop-down at the top right of the pull request's changed files: open the pull request,
  reload comments, show unresolved or all conversations, turn review mode off.

- "Current Issue" tool window: the issue of the checked-out branch (title, state, labels, assignees, milestone,
  description, comments and the comment box), following branch switches. It opens undocked over the editor from
  the status bar widget, "Show Current Issue" (Alt+Shift+U, also in the Git menu) or its button; toolbar: Refresh,
  Open in Tab, Open in Browser, Close Issue, Link Another Issue. On a branch without an issue, "Link an issue…"
  searches the repository's issues by title or number (any state; the open ones updated last before typing).
- Current Issue window: "My notes" under the issue, your own markdown notes per issue, saved as you type and kept
  on this computer only (never sent to GitHub); "Show My Notes" in the toolbar hides or shows them.
- "Link to Branch '…'" in the issue list's right-click menu and the issue tab's menu: makes the issue the
  checked-out branch's issue (status bar, Current Issue window, "Closes #N"); "Unlink from Branch '…'" there and
  in the Current Issue window's toolbar undoes it, also for a branch whose name gives the issue.
- Issue view: the description's task checkboxes can be ticked, in the tab and the Current Issue window, by anyone
  who may edit the issue.
- Issue list: saved filters. "Saved Filters" in the toolbar applies one (a check marks the applied filter), saves
  the current filter under a name, renames and deletes them, and chooses which one the list opens with. They are
  kept IDE-wide.
- "GitHub Actions" tool window: the workflow runs of the checked-out branch (or of every branch), with their jobs
  and steps, updated while they run. Re-run all or failed jobs, cancel a run, open it in the browser, and show a
  job's log in an editor tab.
- "GitHub Notifications" tool window: the GitHub inbox (unread, or all; participating only; one repository),
  read in the background, with a dot on the tool window button while some are unread. Issues and pull requests
  open in their tab, the rest in the browser; Mark as Read, Mark as Done, Unsubscribe, Mark All as Read.
- Project tab: GitHub's saved views as tabs, in GitHub's order. Each view is a board (with its own columns field)
  or a table (one column per field, title first, with the view's columns, grouping and sorting); a roadmap view is
  shown as a table. The view's filter, in GitHub's syntax, decides which items load. Changing the layout, filter,
  columns (header menu, dragging), grouping or sorting (click a header) marks the view as changed: "Save" writes the
  filter, layout and columns to GitHub and keeps the rest in the IDE, "Discard" goes back.
- Project tab: edit an item's text, number, date, option, multi-select and iteration values. In the table,
  double-click a value (or press F2), Delete clears it; on the board, a panel next to the columns shows the selected
  card's values, click one to change it. Cards show the view's visible fields. Changes show at once and go back,
  with a notification, if GitHub refuses.
- GitHub Projects: add items. "Add Item" under each board column and under the table adds a draft issue (title and
  Markdown body) or an issue or pull request of the repository (search by title or number), in that column.
  "Add to Project…" in the issue and pull request lists adds one to a project, with a Status. Cards and rows get
  "Archive", "Remove from Project" (asks first) and, for drafts, "Convert to Issue".
- GitHub Projects: reorder items by dragging cards up or down (or to a place in another column) and, in an
  ungrouped table, rows, while the view has no sort. The order is the project's own, as on GitHub.
- Project board: drag the gap after a column to make it wider or narrower (double-click it for the default
  width); each column's width is remembered per project and columns field.
- "New Pull Request…" (pull request list toolbar, Git branch popup, Git menu) opens a tab for the checked-out
  branch: base branch (the default one first), title and description pre-filled from the single commit or the
  branch name, the repository's pull request template and "Closes #N" for the branch's issue, draft, reviewers,
  labels, assignees, milestone, and the commits it will contain. It warns when the branch isn't pushed, has
  unpushed commits or is behind its remote ("Push…" opens the push dialog), and opens the new pull request's tab
- Pull request actions: Merge (merge commit, squash or rebase, only those the repository allows; the last one
  used is preselected; editable commit title and message; optionally deletes the branch), Ready for Review,
  Convert to Draft, Close and Reopen, in the list's right-click menu and as buttons in the pull request tab, which
  also offers Update Branch (merge or rebase) when the branch is behind and Delete Branch once merged or closed
- Review mode: on a branch checked out for a pull request, the files it changed show its conversations and the
  gutter's "+" in their normal editor tabs, staying on their lines while you edit; comments go on lines of the
  pull request's diff you haven't changed. Switched with "Review: On/Off" in the status bar or the "Review Mode"
  action
- "Check Out" a pull request (list menu and tab): fetches it, then checks out its branch (tracking it when it is
  in this repository; a fork's becomes `pr/N`, pattern in Settings > Tools > GH InPlace > Issues), reusing and
  fast-forwarding a local branch that already has it
- "Open in Worktree": the same branch in a new Git worktree, opened in a new window; reuses the worktree if
  there is one
- The status bar shows "PR #N title" on a branch checked out for a pull request; a click opens its tab
- The pull request tab's sidebar edits reviewers (users and the organization's teams), assignees, labels and the
  milestone
- "Open" at the top of the issue and pull request lists' right-click menus, opening the item in its tab
- Writing a review in the diff viewer, with the bundled GitHub plugin's review UI: the "+" in the gutter (drag
  over several lines for a range) opens a comment that starts a review, joins your pending review, or is posted
  at once on its own. Pending comments are tagged, and "Submit Review…" in Files Changed sends the review as
  Approve, Request Changes or Comment with a summary, or discards it. Approve / Request Changes in the pull
  request tab also submit your pending review. Resolved conversations now start hidden; the comment icon in the
  gutter shows them
- Files Changed marks files you viewed and shows each file's open conversations; "Mark as Viewed" and "Mark as
  Not Viewed" in the context menu, synced with GitHub
- Outdated conversations, on lines that later commits changed, are listed under the files with the code they
  were made on, and can be replied to and resolved there
- Suggested changes in review comments are shown as a diff of the lines they replace

- "Create Branch for Issue" asks what the branch starts from: the current commit, a local or remote branch (the
  default branch is preselected), or a commit, typed or picked from the recent commits of all branches

- Branch name pattern (Settings > Tools > GH InPlace > Issues): new placeholders `{type}` (the issue type), `{label}`, `{milestone}`,
  `{author}`, `{assignee}`, `{owner}`, `{repo}` and `{date}`, and none is required any more, `{number}` included.
  A placeholder without a value is left out with its separator, and the page shows an example as you type

- Review comments in the diff viewer: a pull request's conversations appear under their lines when a file is
  opened from Files Changed, with Reply, Resolve / Unresolve, and edit or delete for your own comments

- "Files Changed" tab in the pull request view: the pull request's changed files from your clone (its commits
  are fetched when missing), for all commits or one, opening in the IDE's diff viewer

- Filter drop-downs in the issue and pull request lists have a cross that clears that one filter, shown while
  it is set. They are as wide as the value they show, and a filter at its default shows only its name

- Pull request tab (double-click in the pull request list): description, the full history (comments, reviews,
  commits, force pushes, review requests, draft changes, merge), merge status, every check of the head commit
  with a link to its details, reviewers and where each stands, and the issues it closes. Comment, approve or
  request changes from the box at the bottom
- `#N` links in issue and pull request text open the pull request's tab when N is a pull request
- Ctrl-clicking `#N` in commit messages and the Git log opens the issue or pull request in an editor tab

- "GitHub Pull Requests" tool window: pull requests of the project's repository with search, state (open,
  closed, merged), author, assignee, review (requested from me, reviewed by me, approved, …), draft, label and
  sort filters, "Review requested from me", "Created by me" and "Assigned to me" presets, and for each pull
  request its state (draft, merged, closed), branches, review decision and CI result

- Sign-in with a personal access token (Settings > Tools > GH InPlace, with a Test button) or the GitHub CLI
- Detection of the project's GitHub repositories
- GitHub GraphQL client and issue search, labels, assignable users and milestones
- "GitHub Issues" tool window: issues of the project's repository with search, state, author, assignee, label,
  milestone and sort filters, "Assigned to me" and "Created by me" presets, paging on scroll, avatars and
  label colors, a repository picker when there are several GitHub remotes, and Open on GitHub / Copy Link
- Issue view in an editor tab: rendered markdown description, full history (comments, labels, assignees,
  renames, milestones, references, close/reopen), sidebar with assignees, labels and milestone, a comment box with
  Write/Preview tabs (Ctrl/Cmd+Enter posts), and editing or deleting your own comments. `#123` links open
  the issue in the IDE
- Create issues (New Issue in the tool window toolbar, the list's context menu, or Find Action) with title,
  markdown body with preview, labels, assignees, milestone and the repository's issue templates
- Edit an issue's title, description, labels, assignees and milestone from its tab (changes show at once and
  roll back if GitHub refuses), and close (as completed or not planned) or reopen it from the tab or the list
- Create Branch for Issue (issue list menu and issue tab): names the branch from a pattern, checks it out, and
  links it to the issue on GitHub
- The checked-out branch's issue in the status bar; click to open it
- Commit messages start with "Closes #N" on an issue's branch, and `#` completes open issues
- Offer to make `#123` in commit messages and the Git log open issues and pull requests in the IDE
- Settings > Tools > GH InPlace > Issues: branch name pattern, linking branches on GitHub, "Closes #N"

- Dates and times follow the system locale and the desktop's 12/24-hour clock, with a choice of format and
  clock in Settings > Tools > GH InPlace

- Project board: a GitHub Project of the repository in an editor tab, with one column per Status (or another
  single-select field). Drag a card or use "Move To" to change its status; filter by text, number, label or
  user, or to this repository. Open it from the GitHub Issues tool window toolbar or Find Action

### Changed

- Issue tab: the assignees, labels and milestone are a "Details" pane behind a divider; drag it to resize the
  pane, or collapse it to a strip with its button. Width and collapsed state are remembered.
- "Add to Project…" is now "Add to GitHub Project…" (with the project board icon), and its popups say what they
  pick: "Add #12 to a GitHub Project", then "Status of #12 in Roadmap".

- Issue and pull request descriptions, comments and review comments are rendered the way the IDE renders Markdown
  (the platform's HTML pane, as in Quick Documentation and the bundled GitHub plugin): the IDE's fonts, code
  blocks, quotes and spacing, and code blocks colored by the IDE's highlighting for their language (by name or file
  extension: `kotlin`, `kt`, `js`, `yml`…). GitHub's HTML is still sanitized; only plain text colors pass.

- Project board: switching the field used for columns no longer reloads the project, since every field's value
  is loaded once.
- Project board: pull requests open in their tab instead of the browser.
- The new-issue body, the comment box and comment editing use the IDE's Markdown editor: highlighting, its
  toolbar, and Editor / Split / Preview buttons above each box. The last choice applies to every box; until then
  the layout follows Settings > Languages & Frameworks > Markdown. The New Issue window is no longer modal, so the
  IDE stays usable while it is open.

### Fixed

- A project tab could stay loading forever after switching views or filters while its items were loading.
- Profile pictures that stayed grey circles, mostly in the issue view: only the first place showing a person was told
  when their picture arrived, and a placeholder already shown was never replaced. A failed picture is tried again
  after a minute.
- A right-click in the issue, pull request, notification and Actions lists selects the row under the mouse, so
  its menu ("Link to Branch", Close, Open...) acts on that row and not on the one selected before.

- Issue titles starting with `<html>` were rendered as HTML in the issue list
- Markdown previews and issue bodies show headings, bold, italics, list markers, link colours, strikethrough and
  `<details>`; single newlines become line breaks as on GitHub.
- Messages with an apostrophe and a parameter, such as "Can't reach GitHub: …", lost the apostrophe and showed
  `{0}` instead of the details
