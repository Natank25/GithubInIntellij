# GithubInJetbrains

An IntelliJ Platform plugin that brings a fuller GitHub integration to JetBrains IDEs, going beyond the bundled
GitHub plugin:

- **Pull requests:** full review workflow, checks/CI status, merge options, reviewers, labels, drafts
- **Issues:** browse, filter, create, edit, comment, link to branches and commits, track
- **GitHub Projects (v2):** boards and tables, item fields, status changes from the IDE
- More later (Actions, Discussions, notifications)

The project is at the template stage: only the sample tool window from the IntelliJ Platform Plugin Template exists.

## Commands

Run everything through the Gradle wrapper. The IDE dependency is cached in `.intellijPlatform/` and `~/.gradle`.

| Task | Command |
|---|---|
| Compile and run all checks | `./gradlew build` |
| Run tests | `./gradlew test` |
| Run one test class | `./gradlew test --tests 'io.github.natank25.PluginSmokeTest'` |
| Plugin compatibility check (slow, downloads IDEs) | `./gradlew verifyPlugin` |
| Build the distributable ZIP | `./gradlew buildPlugin` (output in `build/distributions/`) |
| Launch a sandbox IDE with the plugin | `./gradlew runIde` (interactive; only when the user asks) |

Test results: `build/test-results/test/*.xml`; HTML report: `build/reports/tests/test/index.html`.

Before you say a change is done, run `./gradlew build`. It must pass, and new behavior should have a test.

## Stack

- Kotlin 2.4 (JVM), Gradle 9 with Kotlin DSL, configuration cache on
- IntelliJ Platform Gradle Plugin 2.x; target platform `intellijIdea("2026.2.5.1")` in `build.gradle.kts`
- Dependency versions live in `gradle/libs.versions.toml`; plugin versions live in `settings.gradle.kts`
- Tests: JUnit 4 with the IntelliJ test framework (`BasePlatformTestCase`, a headless IDE)
- CI: `.github/workflows/build.yml` (build, test, verifyPlugin on PRs and pushes to `main`)

## Layout

```
src/main/kotlin/io/github/natank25/   production code, package io.github.natank25
src/main/resources/META-INF/plugin.xml   plugin manifest: extensions, actions, services, dependencies
src/main/resources/messages/MyMessageBundle.properties   all user-facing strings
src/test/kotlin/io/github/natank25/   tests
```

Each feature gets its own subpackage as it is built: `api` (GitHub REST/GraphQL client and models), `auth`, `pr`,
`issues`, `projects`, `ui` (shared components). Keep the UI separate from the API and data layer so the logic can be
tested without Swing.

## IntelliJ Platform conventions

- **Register in plugin.xml.** Tool windows, actions, services, settings and listeners only take effect when they
  are declared there. If a feature appears to do nothing, check the registration first.
- **Threading:** don't block the EDT. Do network calls in coroutines (`Dispatchers.IO`); a project-level service
  can receive a `CoroutineScope` in its constructor. Switch to `Dispatchers.EDT` for UI updates. Reading PSI or the
  VFS requires `readAction {}`; writing to them requires `writeAction {}` / `WriteCommandAction`.
- **Services:** `@Service(Service.Level.PROJECT)` light services, obtained with `project.service<T>()`. Don't
  keep a `Project` in static state.
- **Strings:** user-visible text goes in `MyMessageBundle.properties` and is read through `MyMessageBundle.message`.
  Never hardcode it.
- **UI:** use the Kotlin UI DSL (`com.intellij.ui.dsl.builder.panel {}`) and `JB*` components (`JBList`,
  `JBScrollPane`, ...), and follow the IntelliJ UI guidelines (https://jetbrains.github.io/ui). Use `AllIcons` for
  icons where one fits.
- **Disposables:** register listeners and resources with a parent `Disposable` (a service or the tool window
  content) so the plugin can be unloaded without a restart.
- **Secrets:** tokens go only in `PasswordSafe`. Never log them, write them to files, or put them in persisted state.
- **Bundled GitHub plugin:** `org.jetbrains.plugins.github` ships with the target IDE. If we depend on it (for
  example to reuse its accounts and auth), add `bundledPlugin("org.jetbrains.plugins.github")` in
  `build.gradle.kts` and `<depends>org.jetbrains.plugins.github</depends>` in `plugin.xml`. Its internal APIs can
  change between IDE versions, so keep that usage behind our own interfaces.
- **API lookup:** when you are unsure of a platform API, check the sources of the IntelliJ jars in the Gradle cache,
  the IntelliJ Platform SDK docs (https://plugins.jetbrains.com/docs/intellij) and
  https://github.com/JetBrains/intellij-community. Don't guess signatures.

## Testing

- Extend `BasePlatformTestCase` for anything that needs a project, PSI or services. Test method names must
  start with `test` (JUnit 3 style).
- Test the GitHub API layer against recorded JSON fixtures in `src/test/resources/`, never against live GitHub.
- See `PluginSmokeTest.kt` for the template.

## Git and workflow

- The default branch is `main` (CI triggers on it). Work on feature branches and open PRs.
- Record user-visible changes under `## [Unreleased]` in `CHANGELOG.md`; the release workflow reads it.
- Don't commit `build/`, `.gradle/`, `.intellijPlatform/` or `.idea/` (all gitignored).
