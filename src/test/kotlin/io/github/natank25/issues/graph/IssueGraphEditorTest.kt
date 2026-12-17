package io.github.natank25.issues.graph

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.graph.IssueGraphTest.Companion.read
import java.awt.image.BufferedImage

class IssueGraphEditorTest : BasePlatformTestCase() {
    // An unreachable host: no token is found for it, so nothing goes to the network.
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    fun testOneTabPerRepositoryAndTheProviderCreatesTheGraphEditor() {
        val files = project.service<IssueGraphFiles>()
        val file = files.get(repo)
        assertSame(file, files.get(repo))
        assertEquals("Issue Graph: hello", file.name)
        val provider = IssueGraphEditorProvider()
        assertTrue(provider.accept(project, file))
        assertFalse(provider.accept(project, myFixture.configureByText("a.txt", "").virtualFile))
        assertEquals(FileEditorPolicy.HIDE_DEFAULT_EDITOR, provider.policy)
        val editor = provider.createEditor(project, file)
        try {
            assertInstanceOf(editor.component, IssueGraphPanel::class.java)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testTheCanvasAndTheTreePaintAGraph() {
        val graph = IssueGraph.build(listOf(
            read(1, sub = listOf(2, 3), done = 1),
            read(2, parent = 1, blockedBy = listOf(4)),
            read(3, parent = 1),
            read(4, blocking = listOf(2)),
        ))
        val layout = IssueGraphView.layout(graph, IssueGraphOptions())
        val canvas = IssueGraphCanvas(IssueGraphTest.repo, onSelect = {}, onOpen = {}) { _, _, _, _ -> }
        canvas.show(graph, layout, IssueGraphTest.key(2))
        canvas.setSize(canvas.preferredSize)
        assertTrue(canvas.preferredSize.width > 0)
        val image = BufferedImage(canvas.width, canvas.height, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().also { canvas.paint(it) }.dispose()

        val tree = IssueHierarchyTree(IssueGraphTest.repo, onSelect = {}, onOpen = {})
        tree.show(graph, graph.hierarchyRoots(), null)
        tree.select(IssueGraphTest.key(3), scroll = false)
        assertEquals(IssueGraphTest.key(3), tree.selectedKey())
        assertEquals(3, tree.rowCount)
        // What the tree's UI paints with, not just the field: a Kotlin `cellRenderer = ...` in a JTree subclass sets
        // only JTree's field, and the UI kept the platform's renderer, which shows the key's toString.
        val field = javax.swing.plaf.basic.BasicTreeUI::class.java.getDeclaredField("currentCellRenderer").apply { isAccessible = true }
        val renderer = field.get(tree.ui) as javax.swing.tree.TreeCellRenderer
        val row = tree.getPathForRow(0).lastPathComponent
        val component = renderer.getTreeCellRendererComponent(tree, row, false, true, false, 0, false) as com.intellij.ui.SimpleColoredComponent
        assertEquals("#1  Issue 1  1 of 2 done", component.getCharSequence(false).toString())
    }

    fun testAPinchZoomsAroundThePointUnderTheFingers() {
        val canvas = IssueGraphCanvas(IssueGraphTest.repo, onSelect = {}, onOpen = {}) { _, _, _, _ -> }
        val magnificator = com.intellij.ui.ClientProperty.get(canvas, com.intellij.ui.components.Magnificator.CLIENT_PROPERTY_KEY)!!
        assertEquals(java.awt.Point(200, 100), magnificator.magnify(2.0, java.awt.Point(100, 50)))
        assertEquals(2.0, canvas.zoom)
        // Capped at the largest zoom: the point moves only as far as the zoom did.
        assertEquals(java.awt.Point(125, 62), magnificator.magnify(10.0, java.awt.Point(100, 50)))
        assertEquals(IssueGraphCanvas.MAX_ZOOM, canvas.zoom)
    }
}
