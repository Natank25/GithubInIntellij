package io.github.natank25.api.model

import java.time.Instant

/** A GitHub release. [publishedAt] is null for a draft. */
data class Release(
    val id: Long,
    val tag: String,
    val name: String,
    val body: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val createdAt: Instant,
    val publishedAt: Instant?,
    val url: String,
    val author: String?,
) {
    /** The name GitHub shows: the title, else the tag. */
    val title: String get() = name.ifBlank { tag }
}

/** A release to create. [target] is a branch or commit, used only when [tag] doesn't exist yet. */
data class NewRelease(
    val tag: String,
    val target: String?,
    val name: String,
    val body: String,
    val draft: Boolean,
    val prerelease: Boolean,
)

/** Release notes GitHub wrote from the pull requests merged since the previous release. */
data class GeneratedNotes(val name: String, val body: String)
