package io.github.natank25.issues.graph

import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueWithRelations
import io.github.natank25.api.model.RelatedIssue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IssueGraphTest {
    companion object {
        val repo = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "hello")
        val other = RepoCoordinates(GitHubServer.GITHUB_COM, "octo", "docs")

        fun issue(number: Int, state: IssueState = IssueState.OPEN, repo: RepoCoordinates = this.repo) =
            RelatedIssue("I_$number", repo, number, "Issue $number", state, null, "u")

        fun read(
            number: Int, parent: Int? = null, sub: List<Int> = emptyList(), blockedBy: List<Int> = emptyList(),
            blocking: List<Int> = emptyList(), done: Int = 0,
        ) = IssueWithRelations(
            issue(number), parent?.let(::issue), sub.map(::issue), sub.size, done, blockedBy.map(::issue), blocking.map(::issue),
        )

        fun key(number: Int, repo: RepoCoordinates = this.repo) = IssueKey(repo, number)
    }

    /** 1 has sub-issues 2 and 3; 3 has 4; 5 blocks 2; 6 stands alone; 7 (closed, not read) is 6's... nothing. */
    private val graph = IssueGraph.build(listOf(
        read(1, sub = listOf(3, 2), done = 1),
        read(2, parent = 1, blockedBy = listOf(5)),
        read(3, parent = 1, sub = listOf(4)),
        read(4, parent = 3),
        read(5, blocking = listOf(2)),
        read(6),
    ))

    @Test
    fun `relations from both sides make one edge each, sub-issues in the parent's order`() {
        assertEquals(listOf(key(3), key(2)), graph.children(key(1)))
        assertEquals(key(1), graph.parent(key(2)))
        assertEquals(listOf(key(5)), graph.blockers(key(2)))
        assertEquals(listOf(key(2)), graph.blocked(key(5)))
        assertEquals(4, graph.edges.size)
        assertEquals(1 to 2, graph.nodes.getValue(key(1)).progress)
        assertNull(graph.nodes.getValue(key(2)).progress)
    }

    @Test
    fun `roots, paths, related and connected issues`() {
        assertEquals(listOf(key(1)), graph.hierarchyRoots())
        assertEquals(listOf(key(1), key(3), key(4)), graph.pathFromRoot(key(4)))
        assertEquals(setOf(1, 2, 3, 4, 5).map { key(it) }.toSet(), graph.related())
        assertEquals(setOf(key(1), key(2), key(3), key(4)), graph.connected(key(4), setOf(EdgeKind.PARENT)))
        assertEquals(setOf(1, 2, 3, 4, 5).map { key(it) }.toSet(), graph.connected(key(5)))
        assertEquals(setOf(key(6)), graph.connected(key(6)))
    }

    @Test
    fun `issues mentioned but not read are nodes, open blockers only count open ones`() {
        val g = IssueGraph.build(listOf(
            IssueWithRelations(issue(10), issue(1, repo = other), emptyList(), 0, 0, listOf(issue(11, IssueState.CLOSED), issue(12)), emptyList()),
        ))
        assertTrue(key(1, other) in g.nodes)
        assertEquals(listOf(key(10)), g.children(key(1, other)))
        assertEquals(listOf(key(12)), g.openBlockers(key(10)))
        assertFalse(g.nodes.getValue(key(11)).open)
    }

    @Test
    fun `the views follow the options`() {
        val all = IssueGraphOptions()
        assertEquals(setOf(1, 2, 3, 4, 5).map { key(it) }.toSet(), IssueGraphView.nodes(graph, all))
        assertTrue(key(6) in IssueGraphView.nodes(graph, all.copy(showUnrelated = true)))
        assertEquals(setOf(key(2), key(5)), IssueGraphView.nodes(graph, all.copy(showSubIssues = false)))
        assertEquals(setOf(1, 2, 3, 4).map { key(it) }.toSet(), IssueGraphView.nodes(graph, all.copy(focus = key(4), showBlocking = false)))
        assertEquals(listOf(key(1)), IssueGraphView.roots(graph, all.copy(focus = key(4))))
        assertEquals(emptyList<IssueKey>(), IssueGraphView.roots(graph, all.copy(focus = key(5))))
    }
}
