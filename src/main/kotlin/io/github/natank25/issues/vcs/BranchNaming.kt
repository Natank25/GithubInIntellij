package io.github.natank25.issues.vcs

import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import java.text.Normalizer
import java.time.LocalDate

/** What a branch name pattern can refer to: one issue, its repository, and the day the branch is made. */
data class BranchNameValues(
    val number: Int,
    val title: String,
    val labels: List<String> = emptyList(),
    /** The issue's type (Bug, Feature, ...), when it has one. */
    val type: String? = null,
    val milestone: String? = null,
    val author: String? = null,
    val assignee: String? = null,
    val owner: String = "",
    val repo: String = "",
    val date: LocalDate = LocalDate.now(),
) {
    companion object {
        fun of(issue: Issue, repo: RepoCoordinates, type: String? = null, date: LocalDate = LocalDate.now()) = BranchNameValues(
            number = issue.number,
            title = issue.title,
            labels = issue.labels.map { it.name },
            type = type,
            milestone = issue.milestone?.title,
            author = issue.author?.login,
            assignee = issue.assignees.firstOrNull()?.login,
            owner = repo.owner,
            repo = repo.name,
            date = date,
        )
    }
}

/**
 * Branch names for issues, from a pattern with placeholders (see [Placeholder]), for example `{number}-{title}`
 * gives `17-crash-when-opening-settings`, `{type}/{number}` gives `bug/17`. Every placeholder is optional; one
 * without a value (no label, no milestone, ...) is left out together with its separator. Without `{number}` the
 * issue can't be read back from the branch name, only from the link remembered when the branch was created.
 */
object BranchNaming {
    const val DEFAULT_PATTERN = "{number}-{title}"
    private const val MAX_TITLE_SLUG = 40
    private const val SEPARATORS = "-_./"
    private val ANY_PLACEHOLDER = Regex("""\{([a-z]+)\}""")

    enum class Placeholder(val key: String, internal val value: (BranchNameValues) -> String) {
        NUMBER("number", { it.number.toString() }),
        TITLE("title", { slug(it.title) }),
        TYPE("type", { it.type?.let(::slug).orEmpty() }),
        LABEL("label", { it.labels.firstOrNull()?.let(::slug).orEmpty() }),
        MILESTONE("milestone", { it.milestone?.let(::slug).orEmpty() }),
        AUTHOR("author", { it.author?.let(::slug).orEmpty() }),
        ASSIGNEE("assignee", { it.assignee?.let(::slug).orEmpty() }),
        OWNER("owner", { slug(it.owner) }),
        REPO("repo", { slug(it.repo) }),
        DATE("date", { it.date.toString() });

        val text: String get() = "{$key}"

        companion object {
            fun of(key: String): Placeholder? = entries.firstOrNull { it.key == key }
        }
    }

    /** Placeholders in [pattern] that aren't known, such as `{titel}`, as written. */
    fun unknownPlaceholders(pattern: String): List<String> =
        ANY_PLACEHOLDER.findAll(pattern).filter { Placeholder.of(it.groupValues[1]) == null }.map { it.value }.distinct().toList()

    /** Whether the plugin uses [pattern] (otherwise [DEFAULT_PATTERN]). */
    fun isUsable(pattern: String): Boolean = pattern.isNotBlank() && unknownPlaceholders(pattern).isEmpty()

    /** Whether making a name with [pattern] needs the issue's type, which takes a request of its own. */
    fun needsType(pattern: String): Boolean = Placeholder.TYPE.text in (if (isUsable(pattern)) pattern else DEFAULT_PATTERN)

    /** Whether branch names made with [pattern] can be read back to their issue. */
    fun canReadBack(pattern: String): Boolean = Placeholder.NUMBER.text in pattern

    fun branchName(pattern: String, number: Int, title: String): String = branchName(pattern, BranchNameValues(number, title))

    fun branchName(pattern: String, values: BranchNameValues): String {
        val effective = if (isUsable(pattern)) pattern else DEFAULT_PATTERN
        val raw = ANY_PLACEHOLDER.replace(effective) { match -> Placeholder.of(match.groupValues[1])!!.value(values) }
        return sanitize(raw).ifEmpty { values.number.toString() }
    }

    /** The issue number in [branch] if it was named with [pattern], else null. */
    fun issueNumber(pattern: String, branch: String): Int? {
        if (!isUsable(pattern) || !canReadBack(pattern)) return null
        return readBackRegex(pattern).matchEntire(branch)?.groups?.get("n")?.value?.toIntOrNull()
    }

    /**
     * A regex for names made with [pattern]. A placeholder other than `{number}` may have been empty, in which
     * case sanitizing dropped the separator next to it too; so each one is optional together with the separators
     * before it (or, at the start of a path segment, after it). A repeated `{number}` must repeat the same number.
     */
    private fun readBackRegex(pattern: String): Regex {
        // Alternating literal, placeholder, literal, ..., literal.
        val literals = mutableListOf<String>()
        val placeholders = mutableListOf<Placeholder>()
        var last = 0
        for (match in ANY_PLACEHOLDER.findAll(pattern)) {
            literals += pattern.substring(last, match.range.first)
            placeholders += Placeholder.of(match.groupValues[1])!!
            last = match.range.last + 1
        }
        literals += pattern.substring(last)

        // Move the separators that go away with an empty placeholder into that placeholder's optional group.
        val groups = placeholders.mapIndexed { i, placeholder ->
            if (placeholder == Placeholder.NUMBER) return@mapIndexed null
            val before = literals[i].takeLastWhile { it in SEPARATORS }
            if (before.isNotEmpty()) {
                literals[i] = literals[i].dropLast(before.length)
                "(?:${Regex.escape(before)}.+?)?"
            } else {
                val after = literals[i + 1].takeWhile { it in SEPARATORS }
                literals[i + 1] = literals[i + 1].drop(after.length)
                if (after.isEmpty()) "(?:.+?)?" else "(?:.+?${Regex.escape(after)})?"
            }
        }

        val regex = StringBuilder("^")
        var numberSeen = false
        for (i in placeholders.indices) {
            if (literals[i].isNotEmpty()) regex.append(Regex.escape(literals[i]))
            regex.append(groups[i] ?: (if (numberSeen) "\\k<n>" else "(?<n>\\d+)").also { numberSeen = true })
        }
        if (literals.last().isNotEmpty()) regex.append(Regex.escape(literals.last()))
        return Regex(regex.append('$').toString())
    }

    /** Lowercase ASCII words joined by `-`, accents removed, cut at a word boundary. */
    internal fun slug(title: String): String {
        val ascii = Normalizer.normalize(title, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        val words = ascii.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val result = StringBuilder()
        for (word in words) {
            val next = if (result.isEmpty()) word else "-$word"
            if (result.length + next.length > MAX_TITLE_SLUG) {
                if (result.isEmpty()) result.append(word.take(MAX_TITLE_SLUG))
                break
            }
            result.append(next)
        }
        return result.toString()
    }

    /** Applies git's ref-name rules (see `git check-ref-format`) to a generated name. */
    internal fun sanitize(name: String): String = name
        .replace(Regex("""[\s~^:?*\[\\\u0000-\u001f\u007f]+"""), "-")
        .replace("@{", "-")
        .replace(Regex("\\.{2,}"), ".")
        .replace(Regex("/{2,}"), "/")
        .replace(Regex("-{2,}"), "-")
        .split('/')
        .map { it.trim('.', '-').removeSuffix(".lock") }
        .filter { it.isNotEmpty() }
        .joinToString("/")
        .trim('-', '.', '/')
}
