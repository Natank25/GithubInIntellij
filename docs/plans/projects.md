# Plan: the rest of GitHub Projects

GitHub Projects (v2) comes in five milestones, G1 to G5, after the board that exists today. Order: G1 (data), then
G2 (table), G3 (editing fields), G4 (adding and removing items), G5 (reordering). Each one gets its own branch,
must pass `./gradlew build` and `./gradlew verifyPlugin` (only the known noise), adds tests, and gets a
`CHANGELOG.md` entry. Tick items off in `ROADMAP.md` when they land.

## Context

What exists (`projects/`, `api/ProjectsApi`):
- `ProjectsApi`: the repository's and its owner's open projects, the single-select fields, the items with their
  option in *one* field (`fieldValueByName`), set / clear an option. Reading needs the token's `read:project`
  scope, writing `project`; without them GitHub's `INSUFFICIENT_SCOPES` becomes `GitHubApiError.MissingScopes`.
- `ProjectsRepository`: caches projects and fields (5 minutes), remembers the board's project and field.
- The board in an editor tab (`ProjectBoardFiles`, `ProjectBoardEditorProvider`, `GHInPlace.Project.OpenBoard`):
  `ProjectBoardViewModel` (columns, text filter, "only this repository", optimistic moves rolled back on failure),
  `ProjectBoardPanel` (Swing columns, drag and drop between columns, "Move To" menu), `BoardCardRenderer`.
- Items are issues, pull requests or draft issues. Cards open the issue or pull request tab.

What the roadmap asks for: a table view, editing the other field types, adding items, reordering cards.

## Decisions

- **Load every field value once.** Today the board asks for one field's value per item. The table needs all of
  them, editing needs them, and switching the board's field shouldn't reload. G1 replaces `fieldValueByName` with
  `fieldValues(first: 50)` and keeps all of them on the item; the board derives its columns from that.
- **One tab, two layouts** (decided 2026-12-17). The project tab gets a Board / Table switch (remembered per
  project) over the same loaded data, filter and selection, instead of a second kind of tab.
- **Our own field model.** `ProjectField` is a sealed type: `Text`, `Number`, `Date`, `SingleSelect` (options),
  `Iteration` (iterations with start dates and durations), and `BuiltIn` for GitHub's own columns (title, assignees,
  labels, milestone, repository, linked pull requests, reviewers, parent issue, sub-issue progress), read from the
  item's content and shown read-only in G2 and G3.
- **GitHub's saved views are not reproduced.** The API reads views (layout, filter, visible fields, grouping,
  sorting) but can't apply a view's filter for us. G2 offers our own column choice and sorting.
- **The table starts from GitHub's table view** (decided 2026-12-17). When the project has a table view, the
  table's first columns are that view's visible fields, in its order (`views { layout fields }`); our own column
  choice, once changed, is remembered per project and wins.
- **Same patterns as the rest of the plugin.** Plain view models with `StateFlow`s and fake sources in tests;
  optimistic changes rolled back on failure, as the board's moves already are; GitHub text through
  `plainForSwing`; no experimental UI APIs (no `collaborationTools` here).

## G1: data

- `projectFields.graphql` reads every field: `__typename`, `id`, `name`, `dataType`, plus options for single-select
  and `configuration { iterations { id title startDate duration } completedIterations { ... } }` for iteration
  fields.
- `projectItems.graphql` reads `fieldValues(first: 50)` with the value types (text, number, date, single select,
  iteration) and their `field { ... on ProjectV2FieldCommon { id } }`, in the project's order (`orderBy: POSITION`,
  checked against the schema; G5 depends on it).
- Models: `ProjectField`, `FieldValue` (sealed), `ProjectItem.values: Map<fieldId, FieldValue>`; the board's
  `optionId` becomes a lookup in `values`.
- API mutations: `updateProjectV2ItemFieldValue` for text, number, date, single select and iteration, and
  `clearProjectV2ItemFieldValue` (today's `setOption` becomes one case of a general `setValue`).
- The board keeps working, now from the full data (switching its field no longer reloads).
- Tests: parsing every field and value type from fixtures, including unknown types and missing values; the
  variables of each mutation; the board's columns from the new data.

## G2: table view

- Board / Table switch in the project tab's toolbar.
- `JBTable` with a `ListTableModel` and one `ColumnInfo` per field; title first, with the type icon (issue, pull
  request, draft) and number. The first columns come from the project's first table view on GitHub (its visible
  fields, in order); without one, every field. Columns can be shown and hidden from a header menu and resized; a
  changed choice and the widths are remembered per project.
- Sorting by clicking a column header (text, number, date, option order, iteration start date); the board's text
  filter and "only this repository" apply to the table too.
- Read-only in G2; double-click or Enter opens the issue or pull request tab, as on the board.
- Tests: the table model's rows and columns from a fixture project, sorting per field type, filtering, the
  remembered columns.

## G3: editing fields

- In the table: inline editors per type: a text field, a number field (validated), a date field (ISO date,
  validated; a calendar popup if a public platform date picker exists, otherwise text only), a combo box of
  options, a combo box of iterations (current and upcoming first, then completed). Delete clears a value.
- On the board: an item details panel on the right of the board for the selected card, with every field and the
  same editors; cards show up to two chosen fields under the title (for example the iteration and a date).
- Changes are optimistic: the cell shows the new value at once and goes back, with a notification, if GitHub
  refuses.
- Later, not in G3: editing the built-in fields of issues (title, labels, assignees, milestone) from the table,
  through `IssuesRepository`.
- Tests: value parsing and formatting per type (numbers, dates), the optimistic update and its rollback, the
  mutation sent for each editor.

## G4: adding and removing items

- "Add to Project…" on issues and pull requests (list context menus and their tabs): pick one of the repository's
  projects (the board's remembered one first) and, optionally, a value for the board's field
  (`addProjectV2ItemById`, then `updateProjectV2ItemFieldValue`).
- In the project tab: "+" at the bottom of each board column and of the table, adding a draft item (a title, and a
  body in the Markdown editor; `addProjectV2DraftIssue`) or an existing issue or pull request of the repository
  (picked by number or title search), already in that column.
- Card and row menu: "Archive" (`archiveProjectV2Item`) and "Remove from Project" (`deleteProjectV2Item`, asks
  first); for drafts, "Convert to Issue" (`convertProjectV2DraftIssueItemToIssue`, picking the repository).
- Tests: the mutations' variables; the column's value applied to a new item; the view model's state after adding,
  archiving and removing (optimistic, rolled back on failure).

## G5: reordering

- Drag a card up or down within its column, and rows in the table when it is sorted by the project's order:
  `updateProjectV2ItemPosition` with `afterId` (the card now above it; none for the top). Cards keep the
  project's order within each column, so moving relative to the card above is enough.
- Optimistic, rolled back on failure; a move between columns keeps working as today and also sets the position.
- Tests: the `afterId` chosen for moves to the top, the middle and the bottom of a column, with filtered-out items
  in between.

## Risks

- **Size:** items are paged by 100 and capped at 1000 (as today), with up to 50 field values each. A big project
  is a few seconds to load; the tab shows the board while the rest loads only if that turns out to be needed.
- **Schema details to check before coding:** `items(orderBy: POSITION)`, the exact value types of iteration and
  date values, and which built-in fields come back in `fields`. Fixtures must follow GitHub's real answer.
- **Scopes:** the `project` scope is needed for every change; the existing `MissingScopes` message covers it.
- **Date picker:** the platform may have no public date picker; then dates are typed.

## Verification

- After each milestone: `./gradlew clean build`, `./gradlew verifyPlugin` (only the known noise).
- Tests use fixtures and `example.invalid`, never live GitHub.
- Manual check in `./gradlew runIde` on a project you own with text, number, date, single-select and iteration
  fields: switch between board and table, sort and filter, edit each field type, add a draft and an existing
  issue, archive and remove items, reorder cards in a column.
