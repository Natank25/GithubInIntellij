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
  roots, paths, connected issues, open blockers), `IssueGraphLayout` (an organisation chart: sub-issues hang under their parent with square connectors, an
  issue without a parent under an issue blocking it, three or more childless sub-issues stacked in columns of 8;
  each hierarchy a block, blocks packed in rows biggest first; the other blocking relations are curves between the
  facing sides of the cards, around the cards between them in a column, lighter until one of their issues is
  selected), `IssueGraphView` (what the options show), `IssueGraphViewModel`.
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

## Zooming with a trackpad

- macOS: a pinch goes through the platform's gesture support to the scroll pane's `JBViewport`, which reads the
  canvas's `Magnificator` (public `com.intellij.ui.components`), shows a live preview while the fingers move,
  then calls `IssueGraphCanvas.magnify` and scrolls so the point under the fingers stays put.
- Windows: precision touchpads send a pinch as Ctrl+wheel, which the canvas already zooms on.
- Linux: the JetBrains Runtime reads no pinch gestures, neither on Wayland (no `zwp_pointer_gestures_v1`) nor on
  X11, so none reach the IDE. The graph has Ctrl+= / Ctrl+- / Ctrl+0 (zoom in, out, actual size) so that gesture
  tools such as Touchégg or libinput-gestures can map a pinch to them.

## Layout, second version (2026-12-18)

The first, Sugiyama-style layout (layers for both relations, crossings reduced by barycenters) turned a real
repository into one wide tangle: epics with many sub-issues spread them over one long row, and blocking relations
tied every hierarchy into one block with arrows across the whole width. The chart layout above keeps each
hierarchy compact and readable, and lets blocking relations not move anything.

## Fixed: the hierarchy showed `IssueKey(...)` (2026-12-18)

`IssueHierarchyTree` assigned `cellRenderer = Renderer()` in its `init`. In a `JTree` subclass, Kotlin compiles that
to a write to `JTree`'s protected `cellRenderer` field, so `BasicTreeUI` kept the platform's `NodeRenderer` (from
`Tree`'s constructor), which shows `toString()`. It now calls `setCellRenderer`; the test reads the renderer the UI
paints with.
