package io.github.natank25.issues.graph

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeyboardShortcut
import com.intellij.openapi.actionSystem.ToggleAction
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.ui.PopupHandler
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import com.intellij.ui.scale.JBUIScale
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.ui.LiveRefresh
import io.github.natank25.ui.RightClickSelection
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.awt.BasicStroke
import java.awt.Component
import java.awt.FlowLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Toolkit
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.SwingUtilities

/**
 * The "Issue Graph" tab of one repository: its issues' hierarchy (a tree of parents and sub-issues) and graph
 * (every relation drawn), with a shared selection and a toolbar for what they show.
 */
class IssueGraphPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val file: IssueGraphVirtualFile,
) : BorderLayoutPanel() {
    private val repo: RepoCoordinates = file.repo
    private val viewModel = IssueGraphViewModel(scope) { openOnly -> project.service<IssuesRepository>().issuesWithRelations(repo, openOnly) }

    private val tree = IssueHierarchyTree(repo, onSelect = viewModel::select, onOpen = ::open)
    private val canvas = IssueGraphCanvas(repo, onSelect = viewModel::select, onOpen = ::open) { key, component, x, y ->
        viewModel.select(key)
        ActionManager.getInstance().createActionPopupMenu(PLACE, popupActions()).component.show(component, x, y)
    }
    private val graphScroll = JBScrollPane(canvas).apply { border = JBUI.Borders.empty() }
    private val graphEmpty = JBPanelWithEmptyText()
    private val graphHolder = BorderLayoutPanel()
    private val tabs = JBTabbedPane()
    private val info = JBLabel().apply {
        foreground = NamedColorUtil.getInactiveTextColor()
        border = JBUI.Borders.emptyRight(10)
    }
    private var fitted = false

    val preferredFocus: JComponent get() = if (tabs.selectedIndex == 0) tree else canvas

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, toolbarActions(), true).apply { targetComponent = this@IssueGraphPanel }
        addToTop(BorderLayoutPanel().apply {
            addToCenter(toolbar.component)
            addToRight(info)
            border = JBUI.Borders.customLineBottom(JBUI.CurrentTheme.ToolWindow.borderColor())
        })
        tabs.addTab(MyMessageBundle.message("issue.graph.hierarchy"), AllIcons.Actions.ShowAsTree,
            JBScrollPane(tree).apply { border = JBUI.Borders.empty() })
        tabs.addTab(MyMessageBundle.message("issue.graph.graph"), AllIcons.Graph.Layout, BorderLayoutPanel().apply {
            addToTop(legend())
            addToCenter(graphHolder)
        })
        tabs.addChangeListener { if (tabs.selectedIndex == 1) fitOnce() }
        addToCenter(tabs)

        RightClickSelection.install(tree)
        PopupHandler.installPopupMenu(tree, popupActions(), PLACE)

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        scope.launch(Dispatchers.EDT) { file.requests.filterNotNull().collect(::showRequest) }
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { changed, _ ->
            if (changed.server == repo.server) viewModel.refreshQuietly()
        })
        LiveRefresh.install(this, scope) { viewModel.refreshQuietly() }
        viewModel.refresh()
    }

    private fun render(state: IssueGraphState) {
        tree.show(state.graph, state.roots, state.selected)
        canvas.show(state.graph, state.layout, state.selected)
        val empty = when {
            state.error != null && state.unsupported -> MyMessageBundle.message("issue.graph.unsupported")
            state.error != null -> state.error.toUserMessage()
            state.graph == null || state.loading && state.layout.boxes.isEmpty() -> MyMessageBundle.message("issue.graph.loading")
            else -> null
        }
        tree.emptyText.text = empty ?: MyMessageBundle.message(if (state.options.focus != null) "issue.graph.hierarchy.none.focus" else "issue.graph.hierarchy.none")
        tree.setPaintBusy(state.loading)
        graphEmpty.emptyText.text = empty ?: MyMessageBundle.message("issue.graph.graph.none")
        val showGraph = empty == null && state.layout.boxes.isNotEmpty()
        val wanted: Component = if (showGraph) graphScroll else graphEmpty
        if (graphHolder.componentCount == 0 || graphHolder.getComponent(0) !== wanted) {
            graphHolder.removeAll()
            graphHolder.addToCenter(wanted)
            graphHolder.revalidate()
            graphHolder.repaint()
        }
        if (showGraph && tabs.selectedIndex == 1) fitOnce()
        info.text = infoText(state)
    }

    private fun infoText(state: IssueGraphState): String {
        val graph = state.graph ?: return ""
        val parts = mutableListOf<String>()
        state.options.focus?.let { parts += MyMessageBundle.message("issue.graph.info.focus", label(it)) }
        val read = graph.nodes.values.count { it.issue.repo == repo }
        parts += MyMessageBundle.message(if (state.truncated) "issue.graph.info.truncated" else "issue.graph.info.read", read.toString())
        return parts.joinToString("  ·  ")
    }

    /** The first time the graph shows: zoom out so that it fits, but not below half size. */
    private fun fitOnce() {
        if (fitted || viewModel.state.value.layout.boxes.isEmpty()) return
        fitted = true
        SwingUtilities.invokeLater { canvas.setZoom(maxOf(canvas.fitZoom(), 0.5)) }
    }

    private suspend fun showRequest(request: IssueGraphRequest) {
        val state = viewModel.state.first { it.graph != null && !it.loading || it.error != null }
        val graph = state.graph ?: return
        val key = request.key
        if (key !in graph.nodes) {
            viewModel.select(null)
            info.text = MyMessageBundle.message("issue.graph.info.not.related", label(key))
            return
        }
        val inHierarchy = graph.parent(key) != null || graph.children(key).isNotEmpty()
        val tab = request.tab ?: if (inHierarchy) IssueGraphTab.HIERARCHY else IssueGraphTab.GRAPH
        viewModel.select(key)
        show(key, tab)
    }

    private fun show(key: IssueKey, tab: IssueGraphTab) {
        tabs.selectedIndex = tab.ordinal
        if (tab == IssueGraphTab.HIERARCHY) {
            tree.select(key)
            tree.requestFocusInWindow()
        } else {
            fitOnce()
            SwingUtilities.invokeLater { canvas.reveal(key) }
            canvas.requestFocusInWindow()
        }
    }

    private fun open(key: IssueKey) = IssueEditorOpener.open(project, key.repo, key.number)

    private fun label(key: IssueKey) = if (key.repo == repo) "#${key.number}" else "${key.repo.fullName}#${key.number}"

    private fun selected(): IssueKey? = viewModel.state.value.selected

    private fun graphTab() = tabs.selectedIndex == IssueGraphTab.GRAPH.ordinal

    private fun action(key: String, icon: Icon?, enabled: () -> Boolean = { true }, visible: () -> Boolean = { true }, run: () -> Unit): AnAction =
        object : DumbAwareAction(MyMessageBundle.message(key), null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isVisible = visible()
                e.presentation.isEnabled = enabled()
            }
            override fun actionPerformed(e: AnActionEvent) = run()
        }

    private fun toggle(key: String, icon: Icon?, get: (IssueGraphOptions) -> Boolean,
                       set: (IssueGraphOptions, Boolean) -> IssueGraphOptions): AnAction =
        object : ToggleAction(MyMessageBundle.message(key), null, icon), DumbAware {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun isSelected(e: AnActionEvent) = get(viewModel.state.value.options)
            override fun setSelected(e: AnActionEvent, state: Boolean) = viewModel.setOptions { set(it, state) }
        }

    /** Ctrl (Cmd on macOS) with each of [keys], while the graph has the focus. */
    private fun AnAction.withShortcuts(vararg keys: Int): AnAction = apply {
        val shortcuts = keys.map { KeyboardShortcut(KeyStroke.getKeyStroke(it, Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx), null) }
        registerCustomShortcutSet(CustomShortcutSet(*shortcuts.toTypedArray()), canvas)
    }

    private fun focusToggle(): AnAction = object : ToggleAction(MyMessageBundle.message("issue.graph.focus"), null, AllIcons.General.Locate), DumbAware {
        override fun getActionUpdateThread() = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            super.update(e)
            e.presentation.isEnabled = viewModel.state.value.options.focus != null || selected() != null
        }
        override fun isSelected(e: AnActionEvent) = viewModel.state.value.options.focus != null
        override fun setSelected(e: AnActionEvent, state: Boolean) = viewModel.setOptions { it.copy(focus = if (state) selected() else null) }
    }

    private fun toolbarActions() = DefaultActionGroup().apply {
        add(action("issue.graph.refresh", AllIcons.Actions.Refresh) { viewModel.refresh() })
        addSeparator()
        add(DefaultActionGroup(MyMessageBundle.message("issue.graph.show"), true).apply {
            templatePresentation.icon = AllIcons.Actions.Show
            add(toggle("issue.graph.closed", null, get = { !it.openOnly }) { o, v -> o.copy(openOnly = !v) })
            addSeparator(MyMessageBundle.message("issue.graph.graph"))
            add(toggle("issue.graph.sub.issues", null, get = { it.showSubIssues }) { o, v -> o.copy(showSubIssues = v) })
            add(toggle("issue.graph.blocking", null, get = { it.showBlocking }) { o, v -> o.copy(showBlocking = v) })
            add(toggle("issue.graph.unrelated", null, get = { it.showUnrelated }) { o, v -> o.copy(showUnrelated = v) })
        })
        add(focusToggle())
        addSeparator()
        add(action("issue.graph.expand", AllIcons.Actions.Expandall, visible = { !graphTab() }) { tree.expandAll() })
        add(action("issue.graph.collapse", AllIcons.Actions.Collapseall, visible = { !graphTab() }) { tree.collapseAll() })
        // Keys too, for touchpad gesture tools on Linux, where pinches don't reach the IDE: map a pinch to Ctrl+= and Ctrl+-.
        add(action("issue.graph.zoom.in", AllIcons.Graph.ZoomIn, visible = ::graphTab) { canvas.setZoom(canvas.zoom * 1.25) }
            .withShortcuts(KeyEvent.VK_EQUALS, KeyEvent.VK_PLUS, KeyEvent.VK_ADD))
        add(action("issue.graph.zoom.out", AllIcons.Graph.ZoomOut, visible = ::graphTab) { canvas.setZoom(canvas.zoom / 1.25) }
            .withShortcuts(KeyEvent.VK_MINUS, KeyEvent.VK_SUBTRACT))
        add(action("issue.graph.zoom.actual", AllIcons.Graph.ActualZoom, visible = ::graphTab) { canvas.setZoom(1.0) }
            .withShortcuts(KeyEvent.VK_0, KeyEvent.VK_NUMPAD0))
        add(action("issue.graph.zoom.fit", AllIcons.General.FitContent, visible = ::graphTab) { canvas.setZoom(canvas.fitZoom()) })
    }

    private fun popupActions() = DefaultActionGroup().apply {
        val has = { selected() != null }
        add(action("issue.graph.open", AllIcons.Actions.EditSource, enabled = has) { selected()?.let(::open) })
        add(action("issue.graph.open.browser", AllIcons.General.Web, enabled = has) {
            selected()?.let { key -> viewModel.state.value.graph?.nodes?.get(key)?.issue?.url?.let(BrowserUtil::browse) }
        })
        addSeparator()
        add(action("issue.graph.show.hierarchy", AllIcons.Actions.ShowAsTree, enabled = {
            val key = selected()
            val graph = viewModel.state.value.graph
            key != null && graph != null && (graph.parent(key) != null || graph.children(key).isNotEmpty())
        }, visible = ::graphTab) { selected()?.let { show(it, IssueGraphTab.HIERARCHY) } })
        add(action("issue.graph.show.graph", AllIcons.Graph.Layout, enabled = { selected()?.let { it in viewModel.state.value.layout.boxes } == true },
            visible = { !graphTab() }) { selected()?.let { show(it, IssueGraphTab.GRAPH) } })
        add(action("issue.graph.focus.on", AllIcons.General.Locate, enabled = has) {
            viewModel.setOptions { it.copy(focus = selected()) }
        })
    }

    /** "── Sub-issue   - - Blocks" with the hint for moving around. */
    private fun legend(): JComponent = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(12), JBUI.scale(4))).apply {
        add(JBLabel(MyMessageBundle.message("issue.graph.legend.sub.issue"), LineIcon(dashed = false), JBLabel.LEFT))
        add(JBLabel(MyMessageBundle.message("issue.graph.legend.blocks"), LineIcon(dashed = true), JBLabel.LEFT))
        add(JBLabel(MyMessageBundle.message("issue.graph.legend.hint")).apply { foreground = NamedColorUtil.getInactiveTextColor() })
    }

    private class LineIcon(private val dashed: Boolean) : Icon {
        override fun getIconWidth() = JBUI.scale(26)
        override fun getIconHeight() = JBUI.scale(10)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = if (dashed) IssueGraphCanvas.BLOCK_COLOR else IssueGraphCanvas.PARENT_COLOR
                val w = JBUIScale.scale(1.5f)
                g2.stroke = if (dashed) BasicStroke(w, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, floatArrayOf(JBUIScale.scale(5f), JBUIScale.scale(3f)), 0f)
                else BasicStroke(w)
                val cy = y + iconHeight / 2
                g2.drawLine(x, cy, x + iconWidth - JBUI.scale(5), cy)
                val tip = x + iconWidth
                val a = JBUI.scale(4)
                g2.fillPolygon(intArrayOf(tip, tip - a - 2, tip - a - 2), intArrayOf(cy, cy - a, cy + a), 3)
            } finally {
                g2.dispose()
            }
        }
    }

    private companion object {
        const val PLACE = "GHInPlace.IssueGraph"
    }
}
