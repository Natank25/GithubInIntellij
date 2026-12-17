package io.github.natank25.projects.board

import io.github.natank25.api.model.ProjectSummary
import io.github.natank25.projects.board.ItemSearch.Candidate
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemSearchTest {
    @Test
    fun `nothing typed finds the open ones recently updated, a number loses its hash`() {
        assertEquals("repo:octo/hello is:issue is:open sort:updated-desc", ItemSearch.query("octo/hello", " ", false))
        assertEquals("repo:octo/hello is:pr 42", ItemSearch.query("octo/hello", "#42", true))
        assertEquals("repo:octo/hello is:issue dark theme", ItemSearch.query("octo/hello", " dark theme ", false))
    }

    @Test
    fun `the typed number first, then the newest, without those already in the project`() {
        val issues = listOf(Candidate("I_3", 3, "c", false), Candidate("I_12", 12, "l", false))
        val pullRequests = listOf(Candidate("PR_7", 7, "g", true), Candidate("I_3", 3, "c", false))
        assertEquals(listOf(12, 7, 3), ItemSearch.merge("fix", issues, pullRequests, emptySet()).map { it.number })
        assertEquals(listOf(3, 12), ItemSearch.merge("#3", issues, pullRequests, setOf("PR_7")).map { it.number })
    }

    @Test
    fun `the remembered project comes first`() {
        val a = ProjectSummary("P1", 1, "A", "")
        val b = ProjectSummary("P2", 2, "B", "")
        assertEquals(listOf(b, a), ItemSearch.orderedProjects(listOf(a, b), "P2"))
        assertEquals(listOf(a, b), ItemSearch.orderedProjects(listOf(a, b), null))
    }
}
