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
- **CI failures in the code** ([plan](docs/plans/ci-annotations.md)): check annotations on their lines in the
  editor, following local edits, with re-run, log and the check at Alt+Enter.
- **Pull requests in blame** ([plan](docs/plans/blame-pull-requests.md)): a "Pull Request" column in Git blame,
  opening each line's pull request in its tab.
- **"My work" across repositories** ([plan](docs/plans/my-work.md)): a "GitHub My Work" tool window with review
  requests, my open pull requests and my assigned issues in every repository.
- **Sub-issues and dependencies** ([plan](docs/plans/sub-issues.md)): parent, sub-issues with progress, "blocked
  by" and "blocking" in the issue tab and the Current Issue window, with adding and removing.
- **More for pull requests** ([plan](docs/plans/pull-requests-more.md)): stacks in the tab and as New Pull
  Request's base, re-requesting a review, the merge queue.
- **Run a workflow by hand** ([plan](docs/plans/actions.md)): "Run Workflow…" in the GitHub Actions window, with a
  form for the workflow's inputs.
- **Issue hierarchy and graph** ([plan](docs/plans/issue-graph.md)): a tree of sub-issues and a graph of all
  relations, in one tab per repository.
- **Releases** ([plan](docs/plans/releases.md)): a "GitHub Releases" tool window to browse them, and drafts with
  notes GitHub generates from the pull requests merged since the previous tag.

## 1. Smaller additions (next)

- **Saved replies** for comments.
- **Commit message from the issue:** the linked issue's title as the commit message's start.
- **Time per issue:** time spent tracked locally, next to the issue's notes.
- **GitHub Discussions:** the one idea left from the plugin's first scope.

## 2. Larger additions

- **Actions graphs** ([plan](docs/plans/actions-graphs.md), issue #12): in the GitHub Actions window, a run's
  timeline (queued and running time per job and step), its job graph from `needs:` with the critical path, and
  per workflow the duration trend of the last runs and each job's reliability (failure rate, flaky jobs). Milestones
  A3 to A6.
- **Run workflows locally:** run a workflow or one of its jobs on this machine (through
  [`act`](https://github.com/nektos/act) and Docker), from the GitHub Actions window and the workflow file's
  gutter, with the event, inputs and secrets to use and the output in a run console. Every `runs-on` value
  GitHub hosts (Ubuntu, Windows, macOS, their versions and larger runners) must run; only `self-hosted` labels
  are out of scope. Needs a plan first.
