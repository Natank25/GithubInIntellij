# GH InPlace

An IntelliJ Platform plugin that brings a fuller GitHub integration to JetBrains IDEs, going beyond the bundled
GitHub plugin: issues, pull requests and code review, GitHub Projects, Actions, notifications and releases, without
leaving the IDE.

It is a personal plugin, released on GitHub only: it is not published on JetBrains Marketplace.

## Features

- **Issues:** the "GitHub Issues" tool window with filters, search and saved filters; each issue in an editor tab
  with its timeline and comments; create, edit, close and reopen; sub-issues, "blocked by" and "blocking"; a
  hierarchy tree and a graph of all relations per repository.
- **Branches and commits:** create a branch from an issue, the current branch's issue in the status bar and in the
  "Current Issue" tool window (Alt+Shift+U), "Closes #N" and `#` completion in commit messages, `#N` links in the
  Git log.
- **Pull requests:** the "GitHub Pull Requests" tool window; a tab per pull request with checks, merge state,
  stacks and the merge queue; merge, draft, close and reopen, reviewers and labels; check out, Open in Worktree;
  creating a pull request from the current branch.
- **Code review:** Files Changed with viewed checkmarks, conversations in the diff and in the editor (review mode),
  outdated threads, suggested changes (also applied locally), writing and submitting reviews.
- **Pull requests in Git blame:** a "Pull Request" column opening each line's pull request.
- **GitHub Projects (v2):** a project tab with GitHub's saved views as board or table, editing every field's
  values, adding, archiving and removing items, reordering by drag and drop.
- **GitHub Actions:** the current branch's workflow runs, jobs, steps and logs; re-run, cancel, and run a workflow
  by hand with its inputs.
- **CI annotations:** check runs' errors and warnings on their lines in the editor, with re-run, the log and
  the check at Alt+Enter.
- **Notifications:** the GitHub inbox in a tool window, with an unread dot, balloons and desktop notifications.
- **My Work:** review requests, my open pull requests and my assigned issues across repositories.
- **Releases:** browse them, and draft one with notes GitHub generates.

What comes next is in [ROADMAP.md](ROADMAP.md); changes are in [CHANGELOG.md](CHANGELOG.md), and the design of
each larger feature is in [docs/plans/](docs/plans).

## Requirements

- IntelliJ IDEA 2026.3 or another IDE on the same platform, with the bundled GitHub, Git and Markdown plugins.
- A GitHub token: either a personal access token entered in Settings > Tools > GH InPlace (stored in the IDE's
  password safe), or the [GitHub CLI](https://cli.github.com/) signed in with `gh auth login`. GitHub Projects need
  the `project` scope (`gh auth refresh -s project`); notifications need a classic token or the CLI's token.
- The project's repository must have a GitHub remote; GitHub Enterprise hosts are set in the same settings page.

## Install

With updates (recommended): in Settings > Plugins > ⚙ > Manage Plugin Repositories…, add

```
https://github.com/Natank25/GithubInIntellij/releases/latest/download/updatePlugins.xml
```

then search for "GH InPlace" under Marketplace in Settings > Plugins and install it. The IDE offers each new
release as an update, like any Marketplace plugin.

Without updates: download the ZIP of the latest release from
[Releases](https://github.com/Natank25/GithubInIntellij/releases) and install it with Settings > Plugins > ⚙ >
Install Plugin from Disk… (don't unpack it).

To build it yourself: `./gradlew buildPlugin`, then install `build/distributions/*.zip` the same way.

## Development

| Task | Command |
|---|---|
| Compile and run all checks | `./gradlew build` |
| Run tests | `./gradlew test` |
| Plugin compatibility check | `./gradlew verifyPlugin` |
| Sandbox IDE with the plugin | `./gradlew runIde` |

The `.run/` folder has matching run configurations. Kotlin, Gradle with the IntelliJ Platform Gradle Plugin, and
JUnit with the IntelliJ test framework; sources are under `src/main/kotlin/io/github/natank25/`. Conventions,
package layout and testing rules are in [CLAUDE.md](CLAUDE.md).
