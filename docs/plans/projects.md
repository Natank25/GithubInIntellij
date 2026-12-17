# Plan: the rest of GitHub Projects

GitHub Projects (v2) comes in six milestones, G1 to G6, after the board that exists today. Order: G1 (data), then
G2 (table), G3 (GitHub's views), G4 (editing fields), G5 (adding and removing items), G6 (reordering). Each one gets its own branch,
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
- **One tab, two layouts** (decided 2026-12-17). The board and the table share one project tab, its loaded data,
  filter and selection, instead of a second kind of tab. G2 adds a Board / Table switch; G3 replaces it with
  GitHub's views, each of which is a board or a table.
- **Our own field model.** `ProjectField` is a sealed type: `Text`, `Number`, `Date`, `SingleSelect` (options),
  `Iteration` (iterations with start dates and durations), and `BuiltIn` for GitHub's own columns (title, assignees,
  labels, milestone, repository, linked pull requests, reviewers, parent issue, sub-issue progress), read from the
  item's content and shown read-only in G2 to G4.
- **GitHub's saved views, with Save and Discard** (decided 2026-12-17, replacing "views are not reproduced"). The
  schema, checked by introspection, has everything needed: `ProjectV2.views` gives each view's name, layout
  (`BOARD_LAYOUT`, `TABLE_LAYOUT`, `ROADMAP_LAYOUT`), `filter`, visible `fields`, `groupByFields`,
  `verticalGroupByFields` (the board's columns) and `sortByFields`; `items(query:)` filters items on GitHub with the
  website's filter syntax; `updateProjectV2View` saves a view's `name`, `layout`, `filter` and
  `configuration.visibleFieldIds`. Grouping and sorting can't be saved through the API: changed in the IDE, they
  stay local (remembered per view). Creating, renaming and deleting views (`createProjectV2View`,
  `deleteProjectV2View`) come later.
- **The table starts from GitHub's table view** (decided 2026-12-17). In G2, before views exist in the IDE, the
  table's first columns are the visible fields of the project's first table view, in its order; a changed choice is
  remembered per project. From G3 on, each view's own visible fields are its columns.
- **Same patterns as the rest of the plugin.** Plain view models with `StateFlow`s and fake sources in tests;
  optimistic changes rolled back on failure, as the board's moves already are; GitHub text through
  `plainForSwing`; no experimental UI APIs (no `collaborationTools` here).

## G1: data

Written (2026-12-17) on the `g1` branch. The schema was checked by introspection: items and fields come in the
project's order (`orderBy: POSITION`, also the default), GitHub `Date`s are `yyyy-MM-dd`. GitHub has added
multi-select fields (`ProjectV2MultiSelectField`, values set with `multiSelectOptionIds`); G1 reads and writes them
too, and G4 gets a checkbox list for them. The board view model's `setValue` (optimistic, put back on failure)
is what G4's editors will call. Values of GitHub's own fields (title, assignees, ...) are not kept: the table reads
those from the item's content.

- `projectFields.graphql` reads every field: `__typename`, `id`, `name`, `dataType`, plus options for single-select
  and `configuration { iterations { id title startDate duration } completedIterations { ... } }` for iteration
  fields.
- `projectItems.graphql` reads `fieldValues(first: 50)` with the value types (text, number, date, single select,
  iteration) and their `field { ... on ProjectV2FieldCommon { id } }`, in the project's order (`orderBy: POSITION`,
  checked against the schema; G6 depends on it).
- Models: `ProjectField`, `FieldValue` (sealed), `ProjectItem.values: Map<fieldId, FieldValue>`; the board's
  `optionId` becomes a lookup in `values`.
- API mutations: `updateProjectV2ItemFieldValue` for text, number, date, single select and iteration, and
  `clearProjectV2ItemFieldValue` (today's `setOption` becomes one case of a general `setValue`).
- The board keeps working, now from the full data (switching its field no longer reloads).
- Tests: parsing every field and value type from fixtures, including unknown types and missing values; the
  variables of each mutation; the board's columns from the new data.

## G2: table view

Written (2026-12-17) on the `g2` branch, waiting for a manual check in `runIde`. A "Layout: Board / Table" combo in
the tab's toolbar. The starting columns are the first table view's `configuration.visibleFields` (the view's own
order; `fields` is only "the visible fields"). GitHub's own fields the table can't fill from the item's content
(reviewers, linked pull requests, parent issue, sub-issue progress, tracks, issue type) are left out of the table
and its column menu. Sorting isn't remembered. Pull request items now open their tab (board and table), not the
browser.

- Board / Table switch in the project tab's toolbar (replaced by the view tabs in G3).
- `JBTable` with a `ListTableModel` and one `ColumnInfo` per field; title first, with the type icon (issue, pull
  request, draft) and number. The first columns come from the project's first table view on GitHub (its visible
  fields, in order); without one, every field. Columns can be shown and hidden from a header menu and resized; a
  changed choice and the widths are remembered per project.
- Sorting by clicking a column header (text, number, date, option order, iteration start date); the board's text
  filter and "only this repository" apply to the table too.
- Read-only in G2; double-click or Enter opens the issue or pull request tab, as on the board.
- Tests: the table model's rows and columns from a fixture project, sorting per field type, filtering, the
  remembered columns.

## G3: GitHub's views

Written (2026-12-17) on the `g3` branch, waiting for a manual check in `runIde`. Differences from the plan below:
- "Only this repository" stays a local filter instead of a `repo:` qualifier, which wasn't confirmed against GitHub.
- Save isn't optimistic: the view shows "Saving…" and keeps its changes if GitHub refuses (a notification says why).
- A board view's `groupByFields` (swimlanes on the website) are not shown; only its column field is used.
- Sorting moved from the table's row sorter into the view model, so the board's columns follow the view's sort
  too; a header click cycles ascending, descending, none, and the header shows an arrow.
- Saved settings GitHub can't store (board column field, grouping, sort) replace GitHub's as a whole for that
  view once saved in the IDE (`LocalViewSettings`).
- Column widths stay per project, as in G2; the G2 per-project layout and column choice are gone (now per view).

- API: `views(first: 50)` with `id`, `number`, `name`, `layout`, `filter`, `fields` (visible, in order),
  `groupByFields`, `verticalGroupByFields`, `sortByFields { direction field }`, each field as its id;
  `items(query:)` takes the filter; `updateProjectV2View` for Save. Models: `ProjectView` and `ViewSettings`
  (layout, filter, visible field ids, column field, group-by field, sort), so the saved and the current settings
  are compared as values.
- The project tab shows the views as tabs along the top, in GitHub's order; the last one used is remembered per
  project. A board view shows the board with its `verticalGroupByFields` as columns (the first single-select field
  when it has none); a table view shows the table with its visible fields, sorting and grouping (rows under a
  header per value of the group-by field, collapsible). A roadmap view opens as a table, with a note that roadmaps
  aren't shown in the IDE. A project without views gets one local table view.
- The filter: a text field holding the view's filter in GitHub's syntax (`status:Todo assignee:@me -label:bug`),
  sent as `items(query:)` (debounced) so the items match the website exactly; a GitHub error about the filter is
  shown under the field. "Only this repository" becomes a `repo:owner/name` added to the query (to check against
  GitHub before relying on it). The old local text search goes; the filter does its job.
- Changing the filter, the visible columns or their order, the layout (Board / Table), the board's column field,
  the grouping or the sorting marks the view as modified: a dot on its tab and "Save" and "Discard" in the toolbar.
  "Discard" goes back to the saved settings. "Save" writes the name, layout, filter and visible fields with
  `updateProjectV2View`; the column field, grouping and sorting can't be saved through the API, so they are kept
  locally for that view and Save's tooltip says so. Leaving a modified view keeps its changes until the tab is
  closed, as on the website.
- Items are loaded per filter: switching to a view with another filter loads again (the fields stay cached); views
  with the same filter share the loaded items.
- Tests: parsing views (each layout, missing grouping, unknown layouts); `ViewSettings` comparison and what Save
  sends; the view model switching views, marking them modified, Discard, Save (optimistic, put back on failure) and
  the column field falling back when the view has none; the filter sent as `query`.

## G4: editing fields

Written (2026-12-17) on the `g4` branch, waiting for a manual check in `runIde`. Differences from the plan below:
- The editors are popups (`FieldEditorPopups`) rather than in-cell editors, so the table and the board's details
  panel share them: a text field for text, numbers and dates (validated; Enter saves, empty clears), a list for
  options and iterations (with "None"), checkboxes for multi-select fields (added in G1).
- In the table: double-click a value (or F2) to edit it, Delete to clear it; double-click elsewhere opens the item.
- Dates are typed as year-month-day: the platform has no public date picker.
- Cards show the board view's visible fields (GitHub's own cards do the same), up to three, instead of chosen ones.

- In the table: inline editors per type: a text field, a number field (validated), a date field (ISO date,
  validated; a calendar popup if a public platform date picker exists, otherwise text only), a combo box of
  options, a combo box of iterations (current and upcoming first, then completed). Delete clears a value.
- On the board: an item details panel on the right of the board for the selected card, with every field and the
  same editors; cards show up to two chosen fields under the title (for example the iteration and a date).
- Changes are optimistic: the cell shows the new value at once and goes back, with a notification, if GitHub
  refuses.
- Later, not in G4: editing the built-in fields of issues (title, labels, assignees, milestone) from the table,
  through `IssuesRepository`.
- Tests: value parsing and formatting per type (numbers, dates), the optimistic update and its rollback, the
  mutation sent for each editor.

## G5: adding and removing items

Written (2026-12-17) on the `g5` branch, waiting for a manual check in `runIde`. Differences from the plan below:
- "Add to GitHub Project…" (first "Add to Project…", renamed since a bare "project" reads as the IDE's) is in the
  issue and pull request lists' menus. The tabs have no menu, so there it is reached
  through Find Action (the tabs provide the issue or pull request). The value it sets is for the project's
  default columns field (Status, else the first single-select field), not the board view's.
- "Convert to Issue" creates the issue in the tab's repository rather than asking for one.
- Items added from outside the tab reload the tab through `ProjectItemsChangedListener.TOPIC`.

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

## G6: reordering

Written (2026-12-17) on the `g6` branch, waiting for a manual check in `runIde`. As planned: while the view has no
sort, a line between cards (or rows, in an ungrouped table) shows where a dragged item lands; a drop into another
column sets the value and the position. Dropping above a column's first card puts the item at the top of the
project. With a sort, cards drop onto a column as before.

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
- **GitHub Enterprise Server:** the queries name `ProjectV2MultiSelectField`; an older server without that type
  would refuse the query. Not handled, since the plugin is used with github.com.

## Verification

- After each milestone: `./gradlew clean build`, `./gradlew verifyPlugin` (only the known noise).
- Tests use fixtures and `example.invalid`, never live GitHub.
- Manual check in `./gradlew runIde` on a project you own with text, number, date, single-select and iteration
  fields and several views: switch views and compare them with the website (filter, columns, grouping, sorting),
  change a view and save or discard it, switch between board and table, sort and filter, edit each field type, add a draft and an existing
  issue, archive and remove items, reorder cards in a column.
