package io.github.natank25.ui

import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import org.jetbrains.annotations.Nls

/** A short, user-facing explanation of [GitHubApiError]. */
@Nls
fun GitHubApiError.toUserMessage(): String = when (this) {
    GitHubApiError.Unauthorized -> MyMessageBundle.message("error.unauthorized")
    is GitHubApiError.RateLimited -> resetAt
        ?.let { MyMessageBundle.message("error.rate.limited.until", DateFormats.texts.time(it)) }
        ?: MyMessageBundle.message("error.rate.limited")
    is GitHubApiError.NotFound -> MyMessageBundle.message("error.not.found")
    is GitHubApiError.MissingScopes -> MyMessageBundle.message("error.missing.scopes",
        scopes.joinToString(" / ").ifEmpty { "?" }, scopes.firstOrNull()?.removePrefix("read:") ?: "project")
    is GitHubApiError.GraphQL -> MyMessageBundle.message("error.graphql", messages.joinToString("; "))
    is GitHubApiError.Http -> MyMessageBundle.message("error.http", status, message)
    is GitHubApiError.Network -> MyMessageBundle.message("error.network", message)
}
