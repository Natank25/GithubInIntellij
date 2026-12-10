package io.github.natank25.issues.vcs

import java.text.Normalizer

/**
 * Branch names for issues, from a pattern with `{number}` and `{title}` placeholders, for example
 * `{number}-{title}` gives `17-crash-when-opening-settings`, or `issue/{number}` gives `issue/17`.
 */
object BranchNaming {
    const val DEFAULT_PATTERN = "{number}-{title}"
    private const val NUMBER = "{number}"
    private const val TITLE = "{title}"
    private const val MAX_TITLE_SLUG = 40
    private val PLACEHOLDER = Regex("""\{number\}|\{title\}""")

    /** Null when the pattern is usable, otherwise why not. */
    fun patternProblem(pattern: String): PatternProblem? = when {
        NUMBER !in pattern -> PatternProblem.NO_NUMBER
        pattern.split(NUMBER).size > 2 -> PatternProblem.REPEATED_NUMBER
        else -> null
    }

    fun branchName(pattern: String, number: Int, title: String): String {
        val effective = if (patternProblem(pattern) == null) pattern else DEFAULT_PATTERN
        val raw = effective.replace(NUMBER, number.toString()).replace(TITLE, slug(title))
        return sanitize(raw).ifEmpty { number.toString() }
    }

    /** The issue number in [branch] if it was named with [pattern], else null. */
    fun issueNumber(pattern: String, branch: String): Int? {
        if (patternProblem(pattern) != null) return null
        val regex = StringBuilder("^")
        var last = 0
        for (placeholder in PLACEHOLDER.findAll(pattern)) {
            regex.append(Regex.escape(pattern.substring(last, placeholder.range.first)))
            regex.append(if (placeholder.value == NUMBER) "(\\d+)" else ".+?")
            last = placeholder.range.last + 1
        }
        regex.append(Regex.escape(pattern.substring(last))).append('$')
        Regex(regex.toString()).matchEntire(branch)?.groupValues?.get(1)?.toIntOrNull()?.let { return it }
        // A title without usable characters leaves `{title}` empty, and sanitizing drops its separator.
        val withoutTitle = sanitize(pattern.replace(TITLE, ""))
        return if (withoutTitle != pattern && TITLE in pattern) issueNumber(withoutTitle, branch) else null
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

    enum class PatternProblem { NO_NUMBER, REPEATED_NUMBER }
}
