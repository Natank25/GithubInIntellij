package io.github.natank25.settings

import io.github.natank25.api.GitHubServer
import org.junit.Assert.assertEquals
import org.junit.Test

class GitHubAccountConfigurableTest {
    @Test
    fun `github dot com uses the public API`() {
        assertEquals(GitHubServer.GITHUB_COM, GitHubAccountConfigurable.serverFor("GitHub.com"))
    }

    @Test
    fun `enterprise hosts use the api graphql path`() {
        assertEquals(
            GitHubServer("ghe.example.com", "https://ghe.example.com", "https://ghe.example.com/api/graphql"),
            GitHubAccountConfigurable.serverFor("ghe.example.com"),
        )
    }
}
