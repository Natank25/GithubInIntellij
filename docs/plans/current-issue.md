# Current Issue tool window

The issue linked to the checked-out branch in a "Current Issue" tool window, next to the code. One milestone (C1).

## C1

Written (2026-12-17) on the `current-issue` branch, waiting for a manual check in `runIde`. Differences: the
shortcut is Alt+Shift+U (Alt+Shift+I is the IDE's "Inspect Code" on the editor); "Undock" is the platform's
`SLIDING` tool window type.

- The issue view (`IssueDetailPanel`) takes a repository and number instead of its tab's file, and has a compact
  layout for a narrow window (labels, assignees and milestone under the header instead of a sidebar). The tab
  passes a callback that updates its title.
- Task lists: the description's checkboxes can be ticked by whoever may edit the issue (as on GitHub). The
  renderer makes each checkbox a link with its index (`ghinplace-task:N`) only when the pane asks for it;
  `TaskLists.toggle` flips the N-th `- [ ]` / `- [x]` marker of the markdown, outside code blocks, and the body is
  saved. Works in the issue tab too. Comments' checkboxes stay read-only.
- Tool window "Current Issue" (right, undocked by default the first time, so it floats over the editor; the user
  can dock or float it like any tool window): follows `IssueBranches.currentIssue` (branch switches, the selected
  repository). Toolbar: Refresh, Open in Tab, Open in Browser, Close Issue (the registered action), Link Another
  Issue.
- Without a linked issue: "No issue for this branch" and "Link an Issue…" (a search of the repository's issues
  through GitHub, by title or number, the open ones updated last before anything is typed; the shared
  `ui/SearchPopup`, also used by the board's "Add Item"; remembered with `IssueBranches.remember`). Without a branch: "No branch is checked out". On a
  pull request's branch: a link to the pull request's tab.
- "Link to Branch '…'" (`GHInPlace.Issue.LinkToBranch`, `issues/vcs/LinkIssueToBranchAction`) in the issue list's
  menu and the editor tab menu of an issue tab; hidden without a branch or on a pull request's branch; "Unlink from
  Branch '…'" when already linked, also in the window's toolbar. Unlinking remembers "no issue"
  (`IssueBranches.NO_ISSUE`) so the branch name pattern doesn't link it again.
- "My notes": the user's own markdown notes per issue under the issue (a `MarkdownEditor` in a splitter whose
  proportion is remembered), saved on every change in the app-level `issues/notes/IssueNotes`
  (`ghInPlaceNotes.xml`, not roaming, never sent to GitHub). "Show My Notes" toggles them.
- Opened by the status bar widget (an issue; a pull request still opens its tab), the side bar button, and
  "Show Current Issue" (`GHInPlace.Issue.ShowCurrent`, Alt+Shift+I, also in the Git menu).
- Tests: `TaskLists` (markers, ordered lists, nested, code blocks, out of range), the renderer's task links,
  the view's data from a fake.
