package io.github.natank25.actions.trends

import com.intellij.icons.AllIcons
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import javax.swing.JList
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.ActionsNavigator
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.ScrollablePanel
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.awt.FlowLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * One workflow's trends in an editor tab: its last runs' durations ([TrendChart]) and each job's reliability
 * ([ReliabilityStrip]), for the default branch, one branch or all. A click on a run selects it in the GitHub Actions
 * window.
 */
class WorkflowTrendsPanel(private val project: Project, scope: CoroutineScope, private val file: WorkflowTrendsVirtualFile) : BorderLayoutPanel() {
    private val repo = file.repo
    private val api = ActionsApi(GitHubRestClient(repo.server, token = { project.service<GitHubAuthService>().token(repo.server) }))

    internal val viewModel = TrendsViewModel(
        scope,
        object : TrendsSource {
            override suspend fun runs(branch: String?, count: Int) = api.workflowRuns(repo, file.workflowId, branch, count)
            override suspend fun jobs(runId: Long) = api.jobsOfAllAttempts(repo, runId)
            override suspend fun defaultBranch() = api.defaultBranch(repo)
        },
        service<FinishedJobsService>().cache,
        "${repo.server.host}/${repo.fullName}",
        TrendsSettings(count = PropertiesComponent.getInstance().getInt(COUNT_KEY, 30).takeIf { it in COUNTS } ?: 30),
    )

    private val chart = TrendChart(::selectRun)
    private val strip = ReliabilityStrip(::selectRun)
    private val branches = ComboBox<BranchFilter>().apply { renderer = TextRenderer(::branchText) }
    private val counts = ComboBox(COUNTS.toTypedArray()).apply { renderer = TextRenderer { MyMessageBundle.message("actions.trends.count", it) } }
    private val status = JBLabel()
    private var updating = false

    /** The jobs drawn as lines; null: the five slowest. */
    private var chosenJobs: Set<String>? = null

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, actions(), true).apply { targetComponent = this@WorkflowTrendsPanel }
        addToTop(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4))).apply {
            add(toolbar.component)
            add(branches)
            add(counts)
            add(status)
        })
        val content = ScrollablePanel(VerticalLayout(JBUI.scale(16))).apply {
            border = JBUI.Borders.empty(8, 8, 16, 8)
            add(chart)
            add(strip)
        }
        addToCenter(JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED)
            .apply { border = JBUI.Borders.empty() })

        branches.addActionListener { if (!updating) (branches.selectedItem as? BranchFilter)?.let(viewModel::setBranch) }
        counts.addActionListener {
            if (updating) return@addActionListener
            val count = counts.selectedItem as? Int ?: return@addActionListener
            PropertiesComponent.getInstance().setValue(COUNT_KEY, count, 30)
            viewModel.setCount(count)
        }
        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        viewModel.refresh()
    }

    private fun branchText(filter: BranchFilter): String = when (filter) {
        BranchFilter.Default -> viewModel.state.value.defaultBranch?.let { MyMessageBundle.message("actions.trends.branch.default.named", plainForSwing(it)) }
            ?: MyMessageBundle.message("actions.trends.branch.default")
        is BranchFilter.Named -> plainForSwing(filter.name)
        BranchFilter.All -> MyMessageBundle.message("actions.all.branches")
    }

    private fun render(state: TrendsState) {
        updating = true
        try {
            val options = listOfNotNull(
                BranchFilter.Default,
                file.shownBranch?.takeIf { it != state.defaultBranch }?.let { BranchFilter.Named(it) },
                (state.settings.branch as? BranchFilter.Named)?.takeIf { it.name != file.shownBranch },
                BranchFilter.All,
            )
            if ((0 until branches.itemCount).map { branches.getItemAt(it) } != options) branches.model = DefaultComboBoxModel(options.toTypedArray())
            branches.selectedItem = state.settings.branch
            branches.repaint()
            counts.selectedItem = state.settings.count
        } finally {
            updating = false
        }
        val series = state.series
        chart.show(series)
        chart.jobs = chosenJobs?.let { chosen -> series.jobKeys.filter { it in chosen } } ?: series.jobKeys.take(DEFAULT_JOBS)
        strip.show(JobReliability.of(series))
        status.foreground = if (state.error != null) NamedColorUtil.getErrorForeground() else NamedColorUtil.getInactiveTextColor()
        status.text = when {
            state.error != null -> state.error.toUserMessage()
            !state.loaded -> MyMessageBundle.message("actions.loading")
            state.runs.isEmpty() -> MyMessageBundle.message("actions.trends.empty")
            state.pendingJobs > 0 -> MyMessageBundle.message("actions.trends.reading.jobs", state.pendingJobs)
            state.failedRuns.isNotEmpty() -> MyMessageBundle.message("actions.trends.jobs.failed", state.failedRuns.size)
            else -> MyMessageBundle.message("actions.trends.summary", state.runs.size)
        }
        revalidate()
    }

    private fun selectRun(run: WorkflowRun) {
        chart.selectedRunId = run.id
        strip.selectedRunId = run.id
        project.service<ActionsNavigator>().showRun(repo, run)
    }

    private fun chooseJobs(owner: JComponent) {
        val keys = viewModel.state.value.series.jobKeys
        val shown = chart.jobs.toSet()
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("actions.trends.choose.jobs"), keys, shown, text = { plainForSwing(it) }) { chosen ->
            chosenJobs = chosen
            render(viewModel.state.value)
        }
    }

    private fun actions() = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("actions.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) = viewModel.refresh()
        })
        add(object : DumbAwareAction(MyMessageBundle.message("actions.trends.choose.jobs"), null, AllIcons.General.Filter) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = viewModel.state.value.series.jobKeys.isNotEmpty()
            }
            override fun actionPerformed(e: AnActionEvent) = chooseJobs(e.inputEvent?.component as? JComponent ?: this@WorkflowTrendsPanel)
        })
    }

    /** A combo box item as [text]. */
    private class TextRenderer<T : Any>(private val text: (T) -> String) : ColoredListCellRenderer<T>() {
        override fun customizeCellRenderer(list: JList<out T>, value: T?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value?.let { append(text(it)) }
        }
    }

    private companion object {
        const val PLACE = "GHInPlace.WorkflowTrends"
        const val COUNT_KEY = "GHInPlace.WorkflowTrends.count"
        const val DEFAULT_JOBS = 5
        val COUNTS = listOf(10, 30, 50, 100)
    }
}
