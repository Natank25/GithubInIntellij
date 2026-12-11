package io.github.natank25.search

/** Sort orders GitHub search supports for issues and pull requests, with their `sort:` qualifier. */
enum class SearchSort(val qualifier: String) {
    NEWEST("created-desc"),
    OLDEST("created-asc"),
    RECENTLY_UPDATED("updated-desc"),
    MOST_COMMENTED("comments-desc"),
}

/** A person-based filter (author or assignee). [Nobody] only makes sense for assignees. */
sealed interface PersonFilter {
    data object Any : PersonFilter
    data object Me : PersonFilter
    data object Nobody : PersonFilter
    data class User(val login: String) : PersonFilter
}

sealed interface MilestoneFilter {
    data object Any : MilestoneFilter
    data object None : MilestoneFilter
    data class Titled(val title: String) : MilestoneFilter
}

/** Qualifiers shared by issue and pull request searches. Each returns the terms to add, possibly none. */
object SearchQualifiers {
    fun author(filter: PersonFilter): List<String> = when (filter) {
        PersonFilter.Me -> listOf("author:@me")
        is PersonFilter.User -> listOf("author:${quote(filter.login)}")
        PersonFilter.Any, PersonFilter.Nobody -> emptyList()
    }

    fun assignee(filter: PersonFilter): List<String> = when (filter) {
        PersonFilter.Me -> listOf("assignee:@me")
        PersonFilter.Nobody -> listOf("no:assignee")
        is PersonFilter.User -> listOf("assignee:${quote(filter.login)}")
        PersonFilter.Any -> emptyList()
    }

    /** Items must have every one of [labels]. */
    fun labels(labels: List<String>): List<String> = labels.filter { it.isNotBlank() }.map { "label:${quote(it)}" }

    fun milestone(filter: MilestoneFilter): List<String> = when (filter) {
        MilestoneFilter.None -> listOf("no:milestone")
        is MilestoneFilter.Titled -> listOf("milestone:${quote(filter.title)}")
        MilestoneFilter.Any -> emptyList()
    }

    fun sort(sort: SearchSort): List<String> = listOf("sort:${sort.qualifier}")

    /** Free text, passed through as typed, so it may contain extra qualifiers. */
    fun text(text: String): List<String> = listOfNotNull(text.trim().takeIf { it.isNotEmpty() })

    /**
     * Quotes a qualifier value when it contains spaces or search syntax. GitHub search has no escape for `"`,
     * so double quotes are dropped.
     */
    fun quote(value: String): String {
        val clean = value.replace("\"", "").trim()
        return if (clean.isEmpty() || clean.any { it.isWhitespace() || it in ":(),\\" }) "\"$clean\"" else clean
    }
}
