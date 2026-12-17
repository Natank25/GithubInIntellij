package io.github.natank25.api.model

/**
 * A check run on a commit. [fromActions]: GitHub Actions ran it, so its id is also its job's id (re-run, log).
 */
data class CheckRun(
    val id: Long,
    val name: String,
    val state: RunState,
    val url: String,
    val annotationsCount: Int,
    val fromActions: Boolean,
)

enum class AnnotationLevel {
    NOTICE, WARNING, FAILURE;

    companion object {
        fun of(text: String?): AnnotationLevel = when (text) {
            "failure" -> FAILURE
            "warning" -> WARNING
            else -> NOTICE
        }
    }
}

/**
 * What a check said about lines [startLine]..[endLine] (1-based, inclusive) of [path] (from the repository's
 * root). Columns are 1-based and only given when the annotation is on one line.
 */
data class CheckAnnotation(
    val path: String,
    val startLine: Int,
    val endLine: Int,
    val startColumn: Int?,
    val endColumn: Int?,
    val level: AnnotationLevel,
    val title: String?,
    val message: String,
    val rawDetails: String?,
)
