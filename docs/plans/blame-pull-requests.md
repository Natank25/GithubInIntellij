# Pull requests in blame

In "Annotate with Git Blame", each line shows the pull request that brought it in, and opens it in its tab. One
milestone (B1).

## What the platform and GitHub offer

- The platform's `vcsAnnotationGutterColumnProvider` extension point adds a column to the blame gutter (a
  `LineAnnotationAspect`; a `LineAnnotationAspectAdapter` is also clickable), and
  `vcsAnnotationGutterActionProvider` adds an action to the blame's menu, which finds its line with
  `ShowAnnotateOperationsPopup.getAnnotationLineNumber`. Both are public, for every VCS.
- GitHub GraphQL: `repository.object(oid:)` on a `Commit` has `associatedPullRequests` (number, title, state,
  mergedAt). One request asks for 25 commits through aliases (`c0` … `c24`) in a fixed query file; an unknown
  commit (not pushed) is null.
- GitHub's merge commits ("Merge pull request #N from …") and squash commits ("Title (#N)") name the pull request
  in their subject, known without the network.

## B1

Written (2026-12-17) on the `blame-pull-requests` branch, waiting for a manual check in `runIde`.

- API: `CommitPullRequestsApi` (query `pullRequests/commitPullRequests`); of several pull requests, the first that
  merged the commit, else an open one, else the last.
- `pullrequests/blame/CommitPullRequestsLoader` (no Swing): batches of 25, remembered per project and repository;
  "no pull request" is asked again after 10 minutes, commits GitHub doesn't have every time. `CommitSubjects`: the
  numbers in merge and squash subjects.
- `BlamePullRequests` (project): the file's GitHub repository (the selected one if it is that Git repository's,
  else the first); fills the column at once from the subjects, then from GitHub (whose answer wins), and redraws
  the gutter.
- `PullRequestBlameColumn`: "Pull Request" column, shown by default (hidden like the others from the blame's
  "View" menu), `#N`; tooltip with the title and state; a click opens the pull request's tab. "Open Pull Request
  #N" in the blame's menu.
- Tests: the API (variables, padding, choosing), the loader (batches, cache, expiry), subjects, the column
  (values, tooltip, cursor, no column outside GitHub repositories).
