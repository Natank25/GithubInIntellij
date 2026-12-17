package io.github.natank25.api

/**
 * A GitHub server (github.com or GitHub Enterprise), described with plain strings so the API layer does not
 * depend on the bundled GitHub plugin's classes. Built from the bundled plugin's `GithubServerPath` in `repo/`.
 */
data class GitHubServer(
    /** Host name, for example `github.com`; used to match accounts and `gh` logins. */
    val host: String,
    /** Web URL, for example `https://github.com`. */
    val webUrl: String,
    /** GraphQL endpoint, for example `https://api.github.com/graphql`. */
    val graphQLUrl: String,
) {
    /** REST API root: `https://api.github.com`, or `https://host/api/v3` on GitHub Enterprise. */
    val restUrl: String
        get() = if (graphQLUrl.endsWith("/api/graphql")) graphQLUrl.removeSuffix("/graphql") + "/v3" else graphQLUrl.removeSuffix("/graphql")

    companion object {
        val GITHUB_COM = GitHubServer("github.com", "https://github.com", "https://api.github.com/graphql")
    }
}

/** A repository on a [GitHubServer]. */
data class RepoCoordinates(val server: GitHubServer, val owner: String, val name: String) {
    val fullName: String get() = "$owner/$name"
    val webUrl: String get() = "${server.webUrl.trimEnd('/')}/$owner/$name"

    /** Stable string form, used to persist the user's repository choice. */
    fun toKey(): String = "${server.webUrl}|$owner/$name"
}
