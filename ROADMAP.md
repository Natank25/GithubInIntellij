# Roadmap

What GH InPlace could add next, roughly in order of value. Nothing here is planned in detail: each larger item
gets a milestone plan before any code is written, as issues management did (M0 to M4).

## Done

- **Issues:** list with filters and search, issue tab with timeline and comments, create / edit / close / reopen,
  branches and commits (branch from an issue, current issue in the status bar, "Closes #N", `#N` links).
- **GitHub Projects (v2), first part:** a board with one column per option of a single-select field (such as
  Status); cards move by drag and drop or "Move To".
- **Markdown input:** the IDE's Markdown editor with Editor / Split / Preview for issue bodies and comments.
- **Dates and times** in the system locale, with the desktop's 12/24-hour clock.
- **Pull requests** (P1 to P5, [plan](docs/plans/pull-requests.md)): a "GitHub Pull Requests" tool window; the pull
  request tab with checks and merge state; merge, draft, close and reopen, branch update and deletion, reviewers
  and labels; check out, Open in Worktree and review mode in the editor; Files Changed with viewed checkmarks,
  conversations, outdated threads, suggested changes and writing reviews; creating a pull request from the
  current branch.

## 1. The rest of GitHub Projects (next)

Milestones G1 to G6 are planned in [docs/plans/projects.md](docs/plans/projects.md).

- Every field value of every item loaded once (G1), which the rest builds on.
- A table view: one column per project field, sortable (G2).
- GitHub's saved views as tabs: board or table, filter, columns, grouping and sorting, with Save and Discard (G3).
- Editing other field types: text, number, date, iteration, in the table and in a details panel next to the
  board (G4).
- Adding an issue or pull request to a project; creating, archiving and removing items; converting drafts (G5).
- Reordering cards within a column (G6).

## 2. Smaller additions

- **Notifications:** the GitHub inbox in a tool window, with unread counts.
- **Actions runs:** workflow runs for the current branch, with re-run.
- **Saved filters** for the issue list.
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
