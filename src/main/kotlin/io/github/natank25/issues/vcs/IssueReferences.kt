package io.github.natank25.issues.vcs

import com.intellij.codeInsight.completion.PrefixMatcher
import com.intellij.openapi.vcs.IssueNavigationLink
import io.github.natank25.api.RepoCoordinates
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Small pure helpers around `#123` references in commit messages. */
object IssueReferences {
    private val REFERENCE_BEFORE_CARET = Regex("""(?<![\w#/])#[\p{L}\p{N}_-]*$""")
    private const val ISSUE_REFERENCE_REGEX = "(?<![\\w/#])#(\\d+)\\b"

    /** The `#…` reference being typed just before [offset], including the `#`, or null. */
    fun prefixAt(text: CharSequence, offset: Int): String? {
        val start = maxOf(0, offset - 100)
        return REFERENCE_BEFORE_CARET.find(text.subSequence(start, offset))?.value
    }

    /** The commit message for a branch that belongs to an issue: an empty subject line, then `Closes #N`. */
    fun closesMessage(number: Int): String = "\n\nCloses #$number"

    /** Issue navigation link that opens `#123` in the matching GH InPlace editor tab. */
    fun navigationLink(repo: RepoCoordinates, projectLocationHash: String) = IssueNavigationLink(
        ISSUE_REFERENCE_REGEX,
        "jetbrains://idea/ghinplace/open?project=${encode(projectLocationHash)}&repo=${encode(repo.toKey())}&number=$1",
    )

    fun hasNavigationLink(links: List<IssueNavigationLink>, repo: RepoCoordinates): Boolean =
        links.any {
            it.issueRegexp == ISSUE_REFERENCE_REGEX &&
                it.linkRegexp.startsWith("jetbrains://idea/ghinplace/open?") &&
                it.linkRegexp.contains("&repo=${encode(repo.toKey())}&number=$1")
        }

    /** Replaces earlier browser and Toolbox links for detected repositories, preserving other issue-navigation links. */
    fun migrateLegacyNavigationLinks(
        links: List<IssueNavigationLink>,
        repositories: List<RepoCoordinates>,
        projectLocationHash: String,
    ): List<IssueNavigationLink>? {
        var migrated = false
        val updatedLinks = links.map { link ->
            val repo = repositories.firstOrNull {
                link.issueRegexp == ISSUE_REFERENCE_REGEX && (
                    link.linkRegexp == "${it.webUrl}/issues/$1" ||
                        link.linkRegexp.startsWith("jetbrains://ghinplace/open?") &&
                        link.linkRegexp.contains("&repo=${encode(it.toKey())}&number=$1")
                    )
            } ?: return@map link
            migrated = true
            navigationLink(repo, projectLocationHash)
        }
        return updatedLinks.takeIf { migrated }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)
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
