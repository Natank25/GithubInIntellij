package io.github.natank25.issues.graph

import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.TreeSpeedSearch
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.tree.TreeUtil
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.plainForSwing
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JTree
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath

/**
 * Issues and their sub-issues, nested as deep as they go: the top issues of every hierarchy, or one hierarchy.
 * Each row shows the issue's state, sub-issue progress and whether open issues block it. Expanded rows and the
 * selection survive reloads.
 */
class IssueHierarchyTree(
    private val repo: RepoCoordinates,
    private val onSelect: (IssueKey?) -> Unit,
    private val onOpen: (IssueKey) -> Unit,
) : Tree(DefaultTreeModel(DefaultMutableTreeNode())) {
    private var graph: IssueGraph? = null
    private var roots: List<IssueKey>? = null
    private var updating = false

    init {
        isRootVisible = false
        // Setters, not assignments: in a JTree subclass, Kotlin writes `cellRenderer = ...` and `showsRootHandles = ...`
        // straight to JTree's protected fields, which the tree's UI never notices.
        setShowsRootHandles(true)
        setCellRenderer(Renderer())
        TreeSpeedSearch.installOn(this, false) { path -> (path.lastPathComponent as? DefaultMutableTreeNode)?.let(::text) }
        addTreeSelectionListener { if (!updating) onSelect(selectedKey()) }
        addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) {
                    val path = getPathForLocation(e.x, e.y) ?: return
                    keyOf(path)?.let(onOpen)
                }
            }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) selectedKey()?.let(onOpen)
            }
        })
    }

    fun selectedKey(): IssueKey? = selectionPath?.let(::keyOf)

    /** Shows [roots] of [graph]; rebuilds only when they changed. */
    fun show(graph: IssueGraph?, roots: List<IssueKey>, selected: IssueKey?) {
        updating = true
        try {
            if (graph !== this.graph || roots != this.roots) rebuild(graph, roots)
            select(selected, scroll = false)
        } finally {
            updating = false
        }
    }

    /** Selects [key] where it sits in the hierarchy, expanding its ancestors. */
    fun select(key: IssueKey?, scroll: Boolean = true) {
        if (key == null) {
            clearSelection()
            return
        }
        if (key == selectedKey()) return
        val graph = graph ?: return
        val chain = graph.pathFromRoot(key)
        var node = model.root as DefaultMutableTreeNode
        for (step in chain) {
            node = node.children().toList().filterIsInstance<DefaultMutableTreeNode>().firstOrNull { it.userObject == step } ?: return clearSelection()
        }
        val path = TreePath(node.path)
        selectionPath = path
        if (scroll) scrollPathToVisible(path)
    }

    fun expandAll() = TreeUtil.expandAll(this)

    fun collapseAll() = TreeUtil.collapseAll(this, 0)

    private fun rebuild(graph: IssueGraph?, roots: List<IssueKey>) {
        val first = this.graph == null
        val expanded = expandedKeys()
        this.graph = graph
        this.roots = roots
        val root = DefaultMutableTreeNode()
        if (graph != null) {
            fun add(parent: DefaultMutableTreeNode, key: IssueKey, ancestors: Set<IssueKey>) {
                val node = DefaultMutableTreeNode(key)
                parent.add(node)
                if (key in ancestors) return
                graph.children(key).forEach { add(node, it, ancestors + key) }
            }
            roots.forEach { add(root, it, emptySet()) }
        }
        (model as DefaultTreeModel).setRoot(root)
        if (first || expanded == null) {
            // The first time: everything open when small, else the top two levels.
            if (root.depthFirstEnumeration().toList().size <= EXPAND_ALL_LIMIT) expandAll()
            else root.children().toList().forEach { expandPath(TreePath((it as DefaultMutableTreeNode).path)) }
        } else {
            root.depthFirstEnumeration().toList().filterIsInstance<DefaultMutableTreeNode>()
                .filter { it != root && pathKeys(it) in expanded }
                .forEach { expandPath(TreePath(it.path)) }
        }
    }

    private fun expandedKeys(): Set<List<IssueKey>>? {
        val root = model.root as DefaultMutableTreeNode
        if (root.childCount == 0) return null
        return getExpandedDescendants(TreePath(root))?.toList().orEmpty()
            .mapNotNull { (it.lastPathComponent as? DefaultMutableTreeNode)?.takeIf { node -> node != root }?.let(::pathKeys) }.toSet()
    }

    private fun pathKeys(node: DefaultMutableTreeNode): List<IssueKey> = node.path.mapNotNull { (it as DefaultMutableTreeNode).userObject as? IssueKey }

    private fun keyOf(path: TreePath): IssueKey? = (path.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? IssueKey

    private fun text(node: DefaultMutableTreeNode): String? {
        val key = node.userObject as? IssueKey ?: return null
        val title = graph?.nodes?.get(key)?.issue?.title.orEmpty()
        return "${label(key)} $title"
    }

    private fun label(key: IssueKey) = if (key.repo == repo) "#${key.number}" else "${key.repo.fullName}#${key.number}"

    private inner class Renderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
            val key = (value as? DefaultMutableTreeNode)?.userObject as? IssueKey ?: return
            val graph = graph ?: return
            val node = graph.nodes[key] ?: return
            icon = GHInPlaceIcons.forIssue(node.issue.state, node.issue.stateReason)
            val main = if (node.open) SimpleTextAttributes.REGULAR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES
            append(label(key) + "  ", if (node.open) SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES else SimpleTextAttributes.GRAYED_BOLD_ATTRIBUTES)
            append(plainForSwing(node.issue.title), main)
            node.progress?.let { (done, total) ->
                append("  " + MyMessageBundle.message("issue.relations.progress", done.toString(), total.toString()), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
            }
            val blockers = graph.openBlockers(key)
            if (node.open && blockers.isNotEmpty()) {
                append("  " + MyMessageBundle.message("issue.graph.blocked.by", blockers.joinToString(", ") { label(it) }),
                    SimpleTextAttributes(SimpleTextAttributes.STYLE_SMALLER, IssueGraphCanvas.BLOCK_COLOR))
            }
            toolTipText = plainForSwing(node.issue.title)
        }
    }

    private companion object {
        const val EXPAND_ALL_LIMIT = 300
    }
}
