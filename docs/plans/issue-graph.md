# Issue hierarchy and graph

A repository's issues and their relations in one editor tab: a **Hierarchy** tree (parents and sub-issues, as deep
as they go) and a **Graph** (every issue with relations, sub-issue and blocking arrows). Follows
[sub-issues and dependencies](sub-issues.md).

## Data

One GraphQL query, `issues/issueGraph`, pages through `repository.issues` (50 a page, newest first, open only
unless closed issues are asked for, at most 1000 issues), each with `parent`, `subIssuesSummary`, `subIssues`,
`blockedBy` and `blocking` (50 each). Relations are read from both sides, so a relation to an issue that wasn't
read (closed, another repository's) still shows; that issue becomes a node with what the relation says of it.
A server without these fields gets "This GitHub server has no sub-issues or issue dependencies."

## Written (2026-12-17) on the `issue-graph` branch, waiting for a manual check in `runIde`

- `IssueRelationsApi.issuesWithRelations`, models `IssueWithRelations`, `IssuesWithRelations`.
- `issues/graph/` (no Swing): `IssueGraph` (nodes and edges, one parent per issue, sub-issues in GitHub's order;
  roots, paths, connected issues, open blockers), `IssueGraphLayout` (layered: cycles broken by a depth-first
  search, longest-path layers, sources pulled down next to what they lead to, placeholders for edges that skip
  layers, barycenter sweeps against crossings, items placed under their parents, arrows spread along a card's
  side, connected groups packed in rows), `IssueGraphView` (what the options show), `IssueGraphViewModel`.
- Swing: `IssueHierarchyTree` (state icon, progress "2 of 5 done", "blocked by #4" in red; speed search;
  expansion kept across reloads), `IssueGraphCanvas` (cards with a state stripe, progress and "blocked"; solid
  grey sub-issue arrows, dashed red blocking arrows; selection highlights an issue's arrows and dims the rest;
  drag to pan, Ctrl+wheel to zoom, tooltips; double-click opens the issue), `IssueGraphPanel` (toolbar: Refresh,
  Show ▾ (closed issues; for the graph: sub-issue links, blocking links, issues without relations), "Only issues
  related to the selected one", expand / collapse or zoom in / out / actual / fit; right-click: open, open on
  GitHub, show in the other view, show only its relations).
- Opening: `GHInPlace.Issue.ShowGraph` in the Issues tool window's toolbar and its right-click menu (shows that
  issue), and "Show hierarchy and graph" under the relations in the issue tab and the Current Issue window. The tab
  (`IssueGraphFiles`, one per repository) shows the requested issue in the hierarchy when it has a parent or
  sub-issues, else in the graph. Reloads quietly after issue changes and with the live refresh.
- Tests: the API (paging, limit), `IssueGraph`, `IssueGraphView`, `IssueGraphLayout` (order of layers, no
  overlaps, cycles, anchors), the view model, the editor provider, painting the canvas and the tree.
