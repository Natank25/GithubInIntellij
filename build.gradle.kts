import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.changelog")
    id("org.jetbrains.intellij.platform")
}

// Read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html
dependencies {
    testImplementation(libs.junit)

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea("2026.3.1")
        testFramework(TestFrameworkType.Platform)

        // Add plugin dependencies for compilation here:
        // The IDE's own GitHub plugin: reused for accounts, tokens and repository detection (see CLAUDE.md).
        bundledPlugin("org.jetbrains.plugins.github")
        bundledPlugin("Git4Idea")
        bundledPlugin("org.intellij.plugins.markdown")
        // The platform's code-review UI library, for writing reviews in diffs (experimental API, see CLAUDE.md).
        bundledModule("intellij.platform.collaborationTools")
        bundledModule("intellij.platform.collaborationTools.shared")
    }
}
