package io.github.natank25.repo

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.repo.GitHubRepoContext.Companion.toGitHubServer
import org.jetbrains.plugins.github.api.GithubServerPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitHubRepoContextTest {
    private val a = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "a")
    private val b = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "b")

    @Test
    fun `saved choice wins when still present`() {
        assertEquals(b, GitHubRepoContext.pickRepository(listOf(a, b), b.toKey()))
    }

    @Test
    fun `falls back to first repository`() {
        assertEquals(a, GitHubRepoContext.pickRepository(listOf(a, b), "gone"))
        assertEquals(a, GitHubRepoContext.pickRepository(listOf(a, b), null))
        assertNull(GitHubRepoContext.pickRepository(emptyList(), null))
    }

    @Test
    fun `server paths map to API endpoints`() {
        assertEquals(GitHubServer.GITHUB_COM, GithubServerPath.DEFAULT_SERVER.toGitHubServer())
        val enterprise = GithubServerPath.from("https://ghe.example.com").toGitHubServer()
        assertEquals("ghe.example.com", enterprise.host)
        assertEquals("https://ghe.example.com/api/graphql", enterprise.graphQLUrl)
    }
}
