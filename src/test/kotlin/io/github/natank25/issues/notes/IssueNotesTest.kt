package io.github.natank25.issues.notes

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueNotesTest {
    private val server = GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql")
    private val repo = RepoCoordinates(server, "o", "r")

    @Test
    fun `notes are kept per repository and issue, and blank ones are removed`() {
        val notes = IssueNotes()
        notes.set(repo, 3, "- [ ] ask about the API")
        notes.set(RepoCoordinates(server, "o", "other"), 3, "other repository")
        assertEquals("- [ ] ask about the API", notes.get(repo, 3))
        assertEquals("", notes.get(repo, 4))
        val before = notes.state.modificationCount
        notes.set(repo, 3, "  \n")
        assertTrue(notes.state.modificationCount > before)
        assertEquals("", notes.get(repo, 3))
        assertEquals(listOf("other repository"), notes.state.notes.values.toList())
    }
}
