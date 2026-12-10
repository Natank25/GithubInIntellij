package io.github.natank25.auth

import io.github.natank25.api.GitHubServer

/** One source of GitHub tokens. Returns null when it has none for [server]; never shows UI. */
fun interface GitHubTokenProvider {
    suspend fun token(server: GitHubServer): String?
}

/** Asks each provider in order and returns the first token found. */
class TokenProviderChain(private val providers: List<GitHubTokenProvider>) : GitHubTokenProvider {
    override suspend fun token(server: GitHubServer): String? {
        for (provider in providers) {
            provider.token(server)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }
}
