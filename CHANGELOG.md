<!-- Keep a Changelog guide -> https://keepachangelog.com -->

# GithubInJetbrains Changelog

## [Unreleased]

### Added

- Sign-in with a personal access token (Settings > Tools > GH InPlace, with a Test button) or the GitHub CLI
- Detection of the project's GitHub repositories
- GitHub GraphQL client and issue search, labels, assignable users and milestones
- "GitHub Issues" tool window: issues of the project's repository with search, state, author, assignee, label,
  milestone and sort filters, "Assigned to me" and "Created by me" presets, paging on scroll, avatars and
  label colors, a repository picker when there are several GitHub remotes, and Open on GitHub / Copy Link
- Issue view in an editor tab: rendered markdown description, full history (comments, labels, assignees,
  renames, milestones, references, close/reopen), sidebar with assignees, labels and milestone, a comment box with
  Write/Preview tabs (Ctrl/Cmd+Enter posts), and editing or deleting your own comments. `#123` links open
  the issue in the IDE
