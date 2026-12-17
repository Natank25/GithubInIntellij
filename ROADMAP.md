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

## 1. Pull requests (next)

Milestones P1 to P5 are planned in [docs/plans/pull-requests.md](docs/plans/pull-requests.md).

The main original goal, and where the bundled GitHub plugin is weakest. Reuses the API layer, the list and tab
views, the Markdown editor, label and assignee pickers, and branch linking.

- ~~**List:**~~ done (P1): a "GitHub Pull Requests" tool window with filters (mine, review requested, draft) and CI status icons.
- ~~**PR tab:**~~ done (P2): description, timeline, reviewers, checks (each with status and a link to its logs),
  merge state, and approving or requesting changes.
- **Actions (P3, to be checked in `runIde`):** merge (merge, squash or rebase), mark ready for review or draft,
  close and reopen, update and delete the branch, request reviewers, edit labels, assignees and milestone.
- **Check out locally and review mode (P3, to be checked in `runIde`):** check out a pull request's branch (forks too) or open it in a new
  Git worktree from the list's context menu, then review it in the normal editor tabs: conversations and new
  comments on the changed files, switched on and off.
- **Review (P5, to be checked in `runIde`):** changed files in the IDE's diff viewer with "viewed" checkmarks,
  conversations in the diff and outdated ones below the files, suggested changes shown as diffs, and writing a
  review (line comments in a pending review, single comments, submit or discard) on the platform's
  `collaborationTools`. Later: applying a suggested change.
- **Create from the current branch (P4, to be checked in `runIde`):** title and body pre-filled from its commits,
  the repository's template and linked issue, with "Closes #N"; reviewers, labels, draft; warnings and "Push…"
  when the branch isn't on GitHub yet.

## 2. The rest of GitHub Projects

- A table view: one column per project field.
- Editing other field types on a card: text, number, date, iteration.
- Adding an issue to a project; creating draft items.
- Reordering cards within a column.

## 3. Smaller additions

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
- **Live refresh:** lists and the board check GitHub every few minutes instead of only on Refresh.
