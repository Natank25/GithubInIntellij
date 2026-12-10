package io.github.natank25.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GraphQLQueriesTest {
    @Test
    fun `every document loads and imports each fragment once`() {
        for (name in listOf("issues/searchIssues", "repository/labels", "repository/assignableUsers", "repository/milestones", "user/viewer")) {
            val text = GraphQLQueries.load(name)
            assertTrue(name, text.startsWith("query "))
            assertTrue(name, !text.contains("#import"))
        }
        val search = GraphQLQueries.load("issues/searchIssues")
        assertEquals(1, Regex("fragment IssueFields").findAll(search).count())
    }
}
