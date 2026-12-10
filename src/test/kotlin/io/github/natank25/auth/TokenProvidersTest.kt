package io.github.natank25.auth

import io.github.natank25.api.GitHubServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TokenProvidersTest {
    private val server = GitHubServer.GITHUB_COM

    @Test
    fun `chain returns the first non-blank token in order`() = runBlocking {
        val asked = mutableListOf<String>()
        val chain = TokenProviderChain(listOf(
            GitHubTokenProvider { asked += "ide"; null },
            GitHubTokenProvider { asked += "blank"; " " },
            GitHubTokenProvider { asked += "gh"; "gho_cli" },
            GitHubTokenProvider { asked += "never"; "unused" },
        ))
        assertEquals("gho_cli", chain.token(server))
        assertEquals(listOf("ide", "blank", "gh"), asked)
    }

    @Test
    fun `chain returns null when no provider has a token`() = runBlocking {
        assertNull(TokenProviderChain(listOf(GitHubTokenProvider { null })).token(server))
    }

    @Test
    fun `gh output parsing`() {
        assertEquals("gho_abc123", GhCliTokenProvider.parseTokenOutput(0, "gho_abc123\n"))
        assertNull("signed out", GhCliTokenProvider.parseTokenOutput(1, "no oauth token found for github.com"))
        assertNull("empty", GhCliTokenProvider.parseTokenOutput(0, "\n"))
        assertNull("not a single token", GhCliTokenProvider.parseTokenOutput(0, "some warning\ngho_abc"))
    }

    @Test
    fun `missing gh gives no token`() = runBlocking {
        assertNull(GhCliTokenProvider(findGh = { null }).token(server))
    }

    @Test
    fun `gh is found in the first PATH directory that has it`() {
        val sep = java.io.File.pathSeparator
        val existing = setOf("/opt/b/gh", "/opt/c/gh")
        val found = GhCliTokenProvider.findOnPath("/opt/a$sep$sep/opt/b$sep/opt/c", windows = false) { it.path in existing }
        assertEquals("/opt/b/gh", found)
        assertNull(GhCliTokenProvider.findOnPath(null, windows = false) { true })
    }
}
