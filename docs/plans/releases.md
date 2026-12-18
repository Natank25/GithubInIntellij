# Releases

Browse a repository's releases and draft new ones with notes from the pull requests merged since the last tag.

## What GitHub offers

REST only (GraphQL has releases but neither notes generation nor drafts for everyone):

- `GET /repos/{owner}/{repo}/releases`: newest first, drafts included for those with push access.
- `GET .../tags` for the previous-tag choice; `GET /repos/{owner}/{repo}` for the default branch.
- `POST .../releases/generate-notes` with `tag_name`, `target_commitish`, `previous_tag_name`: GitHub's "What's
  Changed" list of merged pull requests and new contributors, grouped by the repository's `.github/release.yml`.
  Without a previous tag it starts from the latest release.
- `POST .../releases` (`draft: true`), `PATCH .../releases/{id}` (`draft: false` publishes), `DELETE`.

## R1

Written (2026-12-17) on the `releases` branch, waiting for a manual check in `runIde`.

- API: `ReleasesApi`, models `Release`, `NewRelease`, `GeneratedNotes` in `api/model/Releases`.
- `ReleaseVersions` (no Swing): the latest release (newest published, pre-releases only when there is nothing
  else) and the next tag (last number raised: `v1.2.3` to `v1.2.4`, a suffix like `-beta.1` dropped; `v0.1.0` for
  the first).
- `ReleasesViewModel`: the list and the selection, refresh, publish, delete; failures on a flow.
- "GitHub Releases" tool window (bottom): the list (title, tag, Draft / Pre-release / Latest, date) and the selected
  release's notes through `MarkdownPane` (`#N` opens the tab). Toolbar and menu: Draft New Release…, Publish
  Release (drafts), Delete Release, Open on GitHub, Refresh. Double-click opens the release on GitHub. Live refresh
  like the lists.
- `DraftReleaseDialog` (modeless, for the Markdown editor's preview): tag (the next one suggested), target branch
  (the default branch first), previous tag (the latest release's), title, notes with "Generate notes", pre-release.
  "Save Draft" creates a draft only: publishing is a separate, confirmed step in the window.
- Tests: the API with a fixture, `ReleaseVersions`, the view model.

Not done: editing a release's text, uploading assets.
