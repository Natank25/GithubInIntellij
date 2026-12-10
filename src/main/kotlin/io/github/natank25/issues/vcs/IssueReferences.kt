package io.github.natank25.issues.vcs

import com.intellij.codeInsight.completion.PrefixMatcher
import com.intellij.openapi.vcs.IssueNavigationLink
import io.github.natank25.api.RepoCoordinates

/** Small pure helpers around `#123` references in commit messages. */
object IssueReferences {
    private val REFERENCE_BEFORE_CARET = Regex("""(?<![\w#/])#[\p{L}\p{N}_-]*$""")

    /** The `#…` reference being typed just before [offset], including the `#`, or null. */
    fun prefixAt(text: CharSequence, offset: Int): String? {
        val start = maxOf(0, offset - 100)
        return REFERENCE_BEFORE_CARET.find(text.subSequence(start, offset))?.value
    }

    /** The commit message for a branch that belongs to an issue: an empty subject line, then `Closes #N`. */
    fun closesMessage(number: Int): String = "\n\nCloses #$number"

    /** Issue navigation link that turns `#123` in commit messages into a link to the repository's issue. */
    fun navigationLink(repo: RepoCoordinates) = IssueNavigationLink("(?<![\\w/#])#(\\d+)\\b", "${repo.webUrl}/issues/$1")

    fun hasNavigationLink(links: List<IssueNavigationLink>, repo: RepoCoordinates): Boolean =
        links.any { it.linkRegexp.startsWith("${repo.webUrl}/issues/", ignoreCase = true) }
}

/**
 * Matches `#17` and `#crash` against issue lookup strings `#17` and `#Crash when …`: by number prefix, or by
 * words of the title.
 */
class IssuePrefixMatcher(prefix: String) : PrefixMatcher(prefix) {
    private val query = prefix.removePrefix("#").lowercase()

    override fun prefixMatches(name: String): Boolean {
        if (query.isEmpty()) return true
        val text = name.removePrefix("#").lowercase()
        return text.startsWith(query) || text.contains(query)
    }

    override fun cloneWithPrefix(prefix: String): PrefixMatcher = IssuePrefixMatcher(prefix)
}
