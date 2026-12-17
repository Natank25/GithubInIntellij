# Sub-issues and dependencies

GitHub's parent and child issues and "blocked by" links in the issue tab and the Current Issue window. One
milestone (S1).

## What GitHub offers

- GraphQL on `Issue`: `parent`, `subIssues`, `subIssuesSummary { total completed }`, `blockedBy`, `blocking`
  (connections with `totalCount`). Related issues may be in other repositories.
- Mutations: `addSubIssue` / `removeSubIssue` (`issueId`, `subIssueId`), `addBlockedBy` / `removeBlockedBy`
  (`issueId`, `blockingIssueId`).
- Older GitHub Enterprise servers lack these fields, so they are read in a query of their own
  (`issues/issueRelations`), apart from the issue.

## S1

Written (2026-12-17) on the `sub-issues` branch, waiting for a manual check in `runIde`.

- API: `IssueRelationsApi` and models `IssueRelations`, `RelatedIssue`; `IssuesRepository.relations`,
  `addSubIssue`, `removeSubIssue`, `addBlockedBy`, `removeBlockedBy` (both issues are reported changed).
- `IssueDetailViewModel` reads the relations with the issue (`IssueDetailState.relations`); a failure leaves them
  out without an error. `changeRelation` adds or removes, then reloads.
- `IssueDetailPanel`'s details (the tab's pane, the Current Issue window's compact layout): "Parent issue",
  "Sub-issues  1 of 3 done", "Blocked by", and "Blocking" when there are any. Each row: state icon and a link to the
  issue's tab (`owner/name#N` for another repository), with a remove button for whoever may edit the issue. "Add"
  on Sub-issues and Blocked by: a search of the repository's issues, without those already linked.
- Tests: the API (parsing, other repositories, totals, mutations), the view model (relations, failing relations,
  changes).
