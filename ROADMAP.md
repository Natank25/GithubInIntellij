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
- **"Current Issue" tool window** ([plan](docs/plans/current-issue.md)): the checked-out branch's issue next to
  the code, with tickable task lists, linking an issue to the branch, and "Show Current Issue" (Alt+Shift+U).
- **The IDE's Markdown rendering** for issue and pull request text and review comments: the platform's HTML pane
  and code blocks colored by the IDE, still sanitized.
- **Pull request follow-ups**: applying a suggested change, "Delete this worktree after submitting", and review
  mode's "Review" drop-down in the editor.
- **Live refresh** of the issue and pull request lists and the board, every few minutes while on screen.

## Next

Nothing is planned. The one idea left from the plugin's scope is GitHub Discussions.
