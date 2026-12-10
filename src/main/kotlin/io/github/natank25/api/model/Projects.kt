package io.github.natank25.api.model

/** A GitHub Project (v2). */
data class ProjectSummary(val id: String, val number: Int, val title: String, val url: String)

enum class OptionColor { GRAY, BLUE, GREEN, YELLOW, ORANGE, RED, PINK, PURPLE }

data class ProjectOption(val id: String, val name: String, val color: OptionColor, val description: String?)

/** A single-select field such as "Status"; its options are the board's columns. */
data class SingleSelectField(val id: String, val name: String, val options: List<ProjectOption>)

/** One card: an item of the project, with the option it has in the board's field (null: none set). */
data class ProjectItem(val id: String, val optionId: String?, val content: ItemContent)

sealed interface ItemContent {
    val title: String

    /** [repository] is "owner/name". */
    data class IssueItem(val issue: Issue, val repository: String) : ItemContent {
        override val title get() = issue.title
    }

    data class PullRequestItem(
        val number: Int,
        override val title: String,
        val url: String,
        val state: PullRequestState,
        val isDraft: Boolean,
        val author: Actor?,
        val repository: String,
    ) : ItemContent

    data class DraftItem(override val title: String) : ItemContent
}

enum class PullRequestState { OPEN, CLOSED, MERGED }
