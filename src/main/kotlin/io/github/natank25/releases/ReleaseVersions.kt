package io.github.natank25.releases

import io.github.natank25.api.model.Release

/** Tag suggestions for a new release. No Swing. */
object ReleaseVersions {
    private val VERSION = Regex("""^(.*?)(\d+)((?:\.\d+)*)(.*)$""")

    /** The latest published release that isn't a pre-release, else the latest published one. */
    fun latest(releases: List<Release>): Release? {
        val published = releases.filter { !it.draft && it.publishedAt != null }
        return published.filter { !it.prerelease }.maxByOrNull { it.publishedAt!! } ?: published.maxByOrNull { it.publishedAt!! }
    }

    /**
     * The tag after [tag], its last number raised: "v1.2.3" to "v1.2.4", "release-7" to "release-8"; a suffix such
     * as "-beta.1" is dropped. "v0.1.0" without a previous tag; null when [tag] has no number.
     */
    fun next(tag: String?): String? {
        if (tag.isNullOrBlank()) return "v0.1.0"
        val match = VERSION.matchEntire(tag) ?: return null
        val (prefix, first, rest) = match.destructured
        val numbers = (listOf(first) + rest.split('.').filter { it.isNotEmpty() }).map { it.toBigInteger() }.toMutableList()
        numbers[numbers.lastIndex] = numbers.last() + java.math.BigInteger.ONE
        return prefix + numbers.joinToString(".")
    }
}
