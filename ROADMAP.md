# Roadmap

What GH InPlace could add next, roughly in order of value. Nothing here is planned in detail: each larger item
gets a milestone plan before any code is written, as issues management did (M0 to M4).

## Done

- **Issues:** list with filters and search, issue tab with timeline and comments, create / edit / close / reopen,
  branches and commits (branch from an issue, current issue in the status bar, "Closes #N", `#N` links).
- **GitHub Projects (v2)** (G1 to G6, [plan](docs/plans/projects.md)): the project tab with GitHub's saved views
  as tabs (board or table, filter, columns, grouping and sorting, Save and Discard); every field's values, edited
  in the table and in a details panel next to the board; adding drafts, issues and pull requests ("Add to
  Project…" in the lists too), archiving, removing and converting items; reordering by drag and drop.
- **Markdown input:** the IDE's Markdown editor with Editor / Split / Preview for issue bodies and comments.
- **Dates and times** in the system locale, with the desktop's 12/24-hour clock.
- **Pull requests** (P1 to P5, [plan](docs/plans/pull-requests.md)): a "GitHub Pull Requests" tool window; the pull
  request tab with checks and merge state; merge, draft, close and reopen, branch update and deletion, reviewers
  and labels; check out, Open in Worktree and review mode in the editor; Files Changed with viewed checkmarks,
  conversations, outdated threads, suggested changes and writing reviews; creating a pull request from the
  current branch.
- **Notifications** ([plan](docs/plans/notifications.md)): the GitHub inbox in a tool window, read in the
  background, with an unread dot on its button; open, read, done, unsubscribe, all read.
- **Actions runs** ([plan](docs/plans/actions.md)): a tool window with the current branch's workflow runs, their
  jobs and steps, logs, re-run and cancel.
- **Saved filters** for the issue list: save, apply, rename, delete, and the one the list opens with.

## 1. Smaller additions (next)

- **"Current Issue" tool window:** the issue linked to the checked-out branch (follows branch switches): title,
  state, labels, assignees, the body with task checkboxes you can tick, and comments, in a compact view reusing
  the issue tab's. Opens in Undock mode, so it floats over the editor and hides when you go back to the code,
  and can be docked or floated like any tool window. Opened by clicking the status bar widget, a shortcut
  ("Show Current Issue") or its side-bar button; actions to open the issue tab, open in the browser and close it.
  Without a linked issue: "No issue for this branch" and a way to pick one.
- **Issue view on the IDE's built-in Markdown rendering:** issue bodies and comments rendered like the IDE renders
  Markdown, as the review comments now use the platform's components, instead of our own renderer. GitHub's HTML
  stays sanitized.
- **Pull request follow-ups:** applying a suggested change from a review comment; "Delete this worktree after
  submitting" in a review worktree; the library's floating review toolbar in review mode.
- **Live refresh:** lists and the board check GitHub every few minutes instead of only on Refresh.
