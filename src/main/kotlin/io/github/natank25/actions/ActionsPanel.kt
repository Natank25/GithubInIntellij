package io.github.natank25.actions

import io.github.natank25.ui.RightClickSelection
import io.github.natank25.actions.graphs.TimelineView
import io.github.natank25.actions.trends.WorkflowTrendsOpener
import io.github.natank25.actions.graphs.GraphNote
import io.github.natank25.actions.graphs.JobGraph
import io.github.natank25.actions.graphs.JobGraphCanvas
import com.intellij.ui.components.JBTabbedPane
import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Splitter
import com.intellij.ui.AnimatedIcon
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.ActionLink
import com.intellij.ui.JBColor
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.application.ApplicationManager
import io.github.natank25.actions.logs.JobLogStore
import io.github.natank25.actions.logs.JobLogView
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import com.intellij.util.ui.tree.TreeUtil
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.RunState
import io.github.natank25.api.model.WorkflowJob
import io.github.natank25.api.model.WorkflowRun
import io.github.natank25.api.model.WorkflowStep
import io.github.natank25.api.model.Workflow
import io.github.natank25.api.GitHubApiException
import io.github.natank25.ui.ChooserPopups
import com.intellij.openapi.ui.Messages
import kotlinx.coroutines.delay
import javax.swing.JComponent
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.DateFormats
import io.github.natank25.actions.artifacts.ArtifactDownloads
import io.github.natank25.api.model.Artifact
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.time.Instant
import javax.swing.Icon
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.ListSelectionModel
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

/**
 * The "GitHub Actions" tool window: the selected repository's workflow runs, of the checked-out branch or of
 * every branch, and the selected run's jobs and steps.
 */
class ActionsPanel(private val project: Project, private val scope: CoroutineScope) : BorderLayoutPanel() {
    private var repo: RepoCoordinates? = null
    private var viewModel: ActionsViewModel? = null
    private var viewModelScope: CoroutineScope? = null
    private var api: ActionsApi? = null

    private val runsModel = CollectionListModel<WorkflowRun>()
    val list = JBList(runsModel).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = RunRenderer()
        putClientProperty(AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED, true)
    }
    private val jobsRoot = DefaultMutableTreeNode()
    private val jobsTree = Tree(DefaultTreeModel(jobsRoot)).apply {
        isRootVisible = false
        showsRootHandles = true
        cellRenderer = JobRenderer()
        putClientProperty(AnimatedIcon.ANIMATION_IN_RENDERER_ALLOWED, true)
        emptyText.text = MyMessageBundle.message("actions.jobs.select")
    }
    private val timeline = TimelineView(onSelect = ::selectJob, onOpen = ::showLog)

    /** The selected job's log beside the jobs, released with the panel. */
    private val logDisposable = Disposer.newDisposable("GH InPlace job log")
    private val logView = JobLogView(project, logDisposable)
    private val logTitle = JBLabel().apply { border = JBUI.Borders.empty(0, 8) }
    private val openLogTab = ActionLink(MyMessageBundle.message("actions.log.open.tab")) { selectedJob()?.let(::showLog) }.apply {
        border = JBUI.Borders.empty(0, 8)
        isVisible = false
    }

    private val graphCanvas = JobGraphCanvas(onSelect = ::selectJob, onOpen = ::showLog)
    private val graphNote = JBLabel().apply {
        foreground = NamedColorUtil.getInactiveTextColor()
        border = JBUI.Borders.empty(0, 8)
    }
    private var graphKey: Any? = null
    private var graphRunId: Long? = null
    /** The run's graph was fitted to the view with its workflow file's needs. */
    private var graphFitted = false

    private val artifactsModel = CollectionListModel<Artifact>()
    private val artifactsList = JBList(artifactsModel).apply {
        selectionMode = ListSelectionModel.MULTIPLE_INTERVAL_SELECTION
        cellRenderer = ArtifactRenderer()
        emptyText.text = MyMessageBundle.message("actions.artifacts.select")
    }
    private val downloadSelected = ActionLink(MyMessageBundle.message("actions.artifacts.download")) { downloadArtifacts(artifactsList.selectedValuesList) }
    private val downloadAll = ActionLink(MyMessageBundle.message("actions.artifacts.download.all")) { downloadArtifacts(artifactsModel.items) }

    /** The selected run's details: "Jobs" (the tree and the selected job's log), "Timeline", "Graph" and "Artifacts". */
    private val details = JBTabbedPane().apply {
        tabComponentInsets = JBUI.emptyInsets()
        addTab(MyMessageBundle.message("actions.tab.jobs"), OnePixelSplitter(false, "GHInPlace.Actions.JobsLog", 0.35f).apply {
            firstComponent = JBScrollPane(jobsTree).apply { border = JBUI.Borders.empty() }
            secondComponent = BorderLayoutPanel().apply {
                addToTop(BorderLayoutPanel().apply {
                    border = JBUI.Borders.customLineBottom(JBColor.border())
                    preferredSize = JBUI.size(0, 26)
                    addToCenter(logTitle)
                    addToRight(openLogTab)
                })
                addToCenter(logView)
            }
        })
        addTab(MyMessageBundle.message("actions.tab.timeline"), JBScrollPane(timeline).apply { border = JBUI.Borders.empty() })
        addTab(MyMessageBundle.message("actions.tab.graph"), BorderLayoutPanel().apply {
            val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, graphActions(), true).apply { targetComponent = graphCanvas }
            addToTop(BorderLayoutPanel().apply {
                addToLeft(toolbar.component)
                addToCenter(graphNote)
            })
            addToCenter(JBScrollPane(graphCanvas).apply { border = JBUI.Borders.empty() })
        })
        addTab(MyMessageBundle.message("actions.tab.artifacts"), BorderLayoutPanel().apply {
            addToCenter(JBScrollPane(artifactsList).apply { border = JBUI.Borders.empty() })
            addToBottom(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(12), JBUI.scale(4))).apply {
                border = JBUI.Borders.customLineTop(JBColor.border())
                add(downloadSelected)
                add(downloadAll)
            })
        })
    }
    private val allBranches = JBCheckBox(MyMessageBundle.message("actions.all.branches"))
    private val branchLabel = JBLabel().apply { foreground = NamedColorUtil.getInactiveTextColor() }
    private val errorLabel = JBLabel().apply {
        foreground = NamedColorUtil.getErrorForeground()
        border = JBUI.Borders.empty(0, 8, 4, 8)
    }
    private var updating = false
    private var jobsKey: Any? = null

    init {
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, runActions(), true).apply { targetComponent = this@ActionsPanel }
        addToTop(BorderLayoutPanel().apply {
            addToLeft(toolbar.component)
            addToCenter(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), JBUI.scale(4))).apply {
                add(allBranches)
                add(branchLabel)
            })
            addToBottom(errorLabel)
        })
        val splitter = OnePixelSplitter(false, 0.55f).apply {
            firstComponent = JBScrollPane(list).apply { border = JBUI.Borders.empty() }
            secondComponent = details
        }
        addToCenter(splitter)

        allBranches.addActionListener { if (!updating) viewModel?.setAllBranches(allBranches.isSelected) }
        list.addListSelectionListener { e -> if (!e.valueIsAdjusting && !updating) viewModel?.select(list.selectedValue?.id) }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) list.selectedValue?.let { BrowserUtil.browse(it.url) }
            }
        })
        jobsTree.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) selectedJob()?.let(::showLog)
            }
        })
        jobsTree.addTreeSelectionListener {
            timeline.selectedJobId = selectedJob()?.id
            graphCanvas.selectedJobId = selectedJob()?.id
            // A rebuild clears the selection for a moment: the log stays, and is checked once it is restored.
            if (!rebuildingJobs) showSelectedLog()
        }
        jobsTree.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) selectedJob()?.let(::showLog)
            }
        })
        artifactsList.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) downloadArtifacts(artifactsList.selectedValuesList)
            }
        })
        artifactsList.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) downloadArtifacts(artifactsList.selectedValuesList)
            }
        })
        artifactsList.addListSelectionListener { updateArtifactLinks() }
        RightClickSelection.install(artifactsList)
        PopupHandler.installPopupMenu(artifactsList, DefaultActionGroup(object : DumbAwareAction(MyMessageBundle.message("actions.artifacts.download"), null, AllIcons.Actions.Download) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = artifactsList.selectedValuesList.any { !it.expired }
            }
            override fun actionPerformed(e: AnActionEvent) = downloadArtifacts(artifactsList.selectedValuesList)
        }), PLACE)
        RightClickSelection.install(list)
        RightClickSelection.install(jobsTree)
        PopupHandler.installPopupMenu(list, runActions(), PLACE)
        PopupHandler.installPopupMenu(jobsTree, jobActions(), PLACE)

        scope.launch(Dispatchers.EDT) { project.service<GitHubRepoContext>().selected.collect(::showRepository) }
        scope.coroutineContext.job.invokeOnCompletion { ApplicationManager.getApplication().invokeLater { Disposer.dispose(logDisposable) } }
        val navigator = project.service<ActionsNavigator>()
        navigator.panel = this
        scope.coroutineContext.job.invokeOnCompletion { if (navigator.panel === this) navigator.panel = null }
        project.messageBus.connect(scope).subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener {
            scope.launch(Dispatchers.EDT) { updateBranch() }
        })
    }

    /** Whether the shown repository's first branch is set, so a focused run stays. */
    private var branchRead = false

    private fun showRepository(newRepo: RepoCoordinates?) {
        viewModelScope?.cancel()
        viewModel = null
        repo = newRepo
        runsModel.removeAll()
        showJobs(null)
        if (newRepo == null) {
            list.emptyText.text = MyMessageBundle.message("list.no.repository")
            branchLabel.text = ""
            return
        }
        val childScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val actionsApi = ActionsApi(GitHubRestClient(newRepo.server, token = { project.service<GitHubAuthService>().token(newRepo.server) }))
        val model = ActionsViewModel(childScope, object : ActionsSource {
            override suspend fun runs(branch: String?) = actionsApi.runs(newRepo, branch)
            override suspend fun jobs(runId: Long) = actionsApi.jobs(newRepo, runId)
            override suspend fun rerun(runId: Long, failedOnly: Boolean) = actionsApi.rerun(newRepo, runId, failedOnly)
            override suspend fun cancel(runId: Long) = actionsApi.cancel(newRepo, runId)
            override suspend fun workflowFile(path: String, sha: String) = actionsApi.fileText(newRepo, path, sha)
            override suspend fun artifacts(runId: Long) = actionsApi.artifacts(newRepo, runId)
        })
        api = actionsApi
        viewModelScope = childScope
        viewModel = model
        childScope.launch(Dispatchers.EDT) { model.state.collect(::render) }
        childScope.launch(Dispatchers.EDT) {
            model.failures.collect { failure ->
                val key = when (failure.action) {
                    RunAction.RERUN -> "actions.rerun.failed"
                    RunAction.RERUN_FAILED -> "actions.rerun.failed"
                    RunAction.CANCEL -> "actions.cancel.failed"
                }
                notifyFailure(project, MyMessageBundle.message(key), failure.error)
            }
        }
        branchRead = false
        childScope.launch(Dispatchers.EDT) {
            updateBranch()
            model.refresh()
            // After the first branch: setting it drops runs focused before.
            branchRead = true
            focusPending()
        }
    }

    /** The run another view asked to show ([ActionsNavigator]), selected with its timeline once its repository shows. */
    internal fun focusPending() {
        val model = viewModel ?: return
        if (!branchRead) return
        val run = project.service<ActionsNavigator>().take(repo ?: return) ?: return
        model.focus(run)
        details.selectedIndex = TIMELINE_TAB
    }

    /** The checked-out branch's name on GitHub: its upstream's, else its own. */
    private suspend fun updateBranch() {
        val repo = repo ?: return
        val branch = withContext(Dispatchers.Default) {
            val gitRepo = project.service<GitHubRepoContext>().gitRepositoryFor(repo) ?: return@withContext null
            val local = gitRepo.currentBranchName ?: return@withContext null
            gitRepo.getBranchTrackInfo(local)?.remoteBranch?.nameForRemoteOperations ?: local
        }
        if (this.repo == repo) viewModel?.setBranch(branch)
    }

    private fun render(state: ActionsState) {
        updating = true
        try {
            allBranches.isSelected = state.allBranches
            branchLabel.text = when {
                state.allBranches -> ""
                state.branch != null -> MyMessageBundle.message("actions.branch", plainForSwing(state.branch))
                else -> MyMessageBundle.message("actions.no.branch")
            }
            if (runsModel.items != state.runs) {
                runsModel.replaceAll(state.runs)
            }
            val index = state.runs.indexOfFirst { it.id == state.selectedRunId }
            if (index >= 0) list.selectedIndex = index else list.clearSelection()
            list.repaint()
            list.setPaintBusy(state.loading)
            list.emptyText.text = when {
                state.error != null -> state.error.toUserMessage()
                !state.loaded -> MyMessageBundle.message("actions.loading")
                !state.allBranches && state.branch == null -> MyMessageBundle.message("actions.no.branch")
                else -> MyMessageBundle.message("actions.empty")
            }
            errorLabel.text = state.error?.takeIf { state.runs.isNotEmpty() }?.toUserMessage().orEmpty()
            errorLabel.isVisible = errorLabel.text.isNotEmpty()
            jobsTree.emptyText.text = when {
                state.selectedRunId == null -> MyMessageBundle.message("actions.jobs.select")
                state.jobsError != null -> state.jobsError.toUserMessage()
                state.jobs == null -> MyMessageBundle.message("actions.loading")
                else -> MyMessageBundle.message("actions.jobs.empty")
            }
            showJobs(state.jobs)
            timeline.show(state.selectedRun, state.jobs)
            showGraph(state)
            showArtifacts(state)
        } finally {
            updating = false
        }
    }

    /** The selected run's artifacts, their count in the tab's title. */
    private fun showArtifacts(state: ActionsState) {
        val artifacts = state.artifacts.orEmpty()
        if (artifactsModel.items != artifacts) {
            val selected = artifactsList.selectedValuesList.map { it.id }.toSet()
            artifactsModel.replaceAll(artifacts)
            artifactsList.selectedIndices = artifacts.withIndex().filter { it.value.id in selected }.map { it.index }.toIntArray()
        }
        details.setTitleAt(ARTIFACTS_TAB, if (artifacts.isEmpty()) MyMessageBundle.message("actions.tab.artifacts")
        else MyMessageBundle.message("actions.tab.artifacts.count", artifacts.size))
        artifactsList.emptyText.text = when {
            state.selectedRunId == null -> MyMessageBundle.message("actions.artifacts.select")
            state.artifactsError != null -> state.artifactsError.toUserMessage()
            state.artifacts == null -> MyMessageBundle.message("actions.artifacts.loading")
            else -> MyMessageBundle.message("actions.artifacts.empty")
        }
        updateArtifactLinks()
    }

    private fun updateArtifactLinks() {
        downloadSelected.isEnabled = artifactsList.selectedValuesList.any { !it.expired }
        downloadAll.isEnabled = artifactsModel.items.count { !it.expired } > 0
    }

    private fun downloadArtifacts(artifacts: List<Artifact>) {
        val repo = repo ?: return
        val api = api ?: return
        ArtifactDownloads.download(project, api, repo, artifacts)
    }

    /** Rebuilds the tree when the jobs changed, keeping the selection; unfinished and failed jobs are expanded. */
    private fun showJobs(jobs: List<WorkflowJob>?) {
        if (jobs == jobsKey) {
            jobsTree.repaint()
            return
        }
        jobsKey = jobs
        val selected = (selectedNode()?.userObject as? WorkflowJob)?.id
        rebuildingJobs = true
        try {
            rebuildJobs(jobs, selected)
        } finally {
            rebuildingJobs = false
        }
        // The selected job may have finished: its log shows now.
        showSelectedLog()
    }

    /** The jobs tree is being rebuilt from new jobs. */
    private var rebuildingJobs = false

    private fun rebuildJobs(jobs: List<WorkflowJob>?, selected: Long?) {
        jobsRoot.removeAllChildren()
        jobs.orEmpty().forEach { job ->
            jobsRoot.add(DefaultMutableTreeNode(job).apply { job.steps.forEach { add(DefaultMutableTreeNode(it, false)) } })
        }
        (jobsTree.model as DefaultTreeModel).reload()
        jobsRoot.children().toList().filterIsInstance<DefaultMutableTreeNode>().forEach { node ->
            val job = node.userObject as WorkflowJob
            if (!job.state.finished || job.state == RunState.FAILURE) jobsTree.expandPath(TreeUtil.getPathFromRoot(node))
            if (job.id == selected) jobsTree.selectionPath = TreeUtil.getPathFromRoot(node)
        }
    }

    /** Selects [job] in the tree (and so in the timeline); null clears the selection. */
    private fun selectJob(job: WorkflowJob?) {
        val node = job?.let { j ->
            jobsRoot.children().toList().filterIsInstance<DefaultMutableTreeNode>().firstOrNull { (it.userObject as? WorkflowJob)?.id == j.id }
        }
        if (node == null) jobsTree.clearSelection() else jobsTree.selectionPath = TreeUtil.getPathFromRoot(node)
        timeline.selectedJobId = job?.id
        graphCanvas.selectedJobId = job?.id
    }

    /** The job graph of the selected run, laid out by its workflow file's needs when it could be read. */
    private fun showGraph(state: ActionsState) {
        val key = Triple(state.selectedRunId, state.jobs, state.workflowFile)
        if (key == graphKey) return
        graphKey = key
        val newRun = state.selectedRunId != graphRunId
        graphRunId = state.selectedRunId
        val jobs = state.jobs
        if (jobs == null) {
            graphCanvas.show(null, newRun)
            graphNote.text = ""
            timeline.highlighted = emptySet()
            return
        }
        val file = state.workflowFile
        val note = when (file) {
            is WorkflowFileState.Loaded -> null
            WorkflowFileState.Missing -> GraphNote.NO_FILE
            WorkflowFileState.Unreadable -> GraphNote.UNREADABLE
            is WorkflowFileState.Failed -> GraphNote.FAILED
            WorkflowFileState.None, WorkflowFileState.Loading -> GraphNote.LOADING
        }
        val graph = JobGraph.of((file as? WorkflowFileState.Loaded)?.jobs, jobs, note)
        graphCanvas.show(graph, newRun)
        timeline.highlighted = graph.criticalJobIds
        graphNote.text = when (note) {
            null -> ""
            GraphNote.LOADING -> MyMessageBundle.message("actions.graph.note.loading")
            GraphNote.NO_FILE -> MyMessageBundle.message("actions.graph.note.no.file")
            GraphNote.UNREADABLE -> MyMessageBundle.message("actions.graph.note.unreadable")
            GraphNote.FAILED -> MyMessageBundle.message("actions.graph.note.failed", (file as WorkflowFileState.Failed).error.toUserMessage())
        }
        // Fit when a run shows, and once more when its needs arrive; later reads keep the user's zoom.
        if (newRun) graphFitted = false
        if (newRun || (note == null && !graphFitted)) {
            graphFitted = note == null
            SwingUtilities.invokeLater { graphCanvas.setZoom(graphCanvas.fitZoom()) }
        }
    }

    private fun graphActions() = DefaultActionGroup().apply {
        fun zoom(key: String, icon: Icon, to: () -> Double) = object : DumbAwareAction(MyMessageBundle.message(key), null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = graphCanvas.graph != null
            }
            override fun actionPerformed(e: AnActionEvent) = graphCanvas.setZoom(to())
        }
        add(zoom("issue.graph.zoom.in", AllIcons.Graph.ZoomIn) { graphCanvas.zoom * 1.25 })
        add(zoom("issue.graph.zoom.out", AllIcons.Graph.ZoomOut) { graphCanvas.zoom / 1.25 })
        add(zoom("issue.graph.zoom.actual", AllIcons.Graph.ActualZoom) { 1.0 })
        add(zoom("issue.graph.zoom.fit", AllIcons.General.FitContent) { graphCanvas.fitZoom() })
    }

    private fun selectedNode(): DefaultMutableTreeNode? = jobsTree.selectionPath?.lastPathComponent as? DefaultMutableTreeNode

    /** The selected job, or the job of the selected step. */
    private fun selectedJob(): WorkflowJob? {
        val node = selectedNode() ?: return null
        return (node.userObject as? WorkflowJob) ?: ((node.parent as? DefaultMutableTreeNode)?.userObject as? WorkflowJob)
    }

    private var logJob: Job? = null

    /** The job whose log is beside the jobs (and the step it was shown for). */
    private var logShown: Pair<Long, Int?>? = null
    private var logLoad: Job? = null

    /**
     * The selected job's log beside the jobs, read once per job; a selected step is opened and scrolled to. GitHub
     * gives a job's log once it finished.
     */
    private fun showSelectedLog() {
        val job = selectedJob()
        val step = (selectedNode()?.userObject as? WorkflowStep)?.number
        val repo = repo
        val api = api
        openLogTab.isVisible = job?.state?.finished == true
        if (job == null || repo == null || api == null) {
            logShown = null
            logLoad?.cancel()
            logTitle.text = ""
            logView.showMessage(MyMessageBundle.message("actions.log.select"))
            return
        }
        logTitle.text = plainForSwing(job.name)
        if (!job.state.finished) {
            logShown = null
            logLoad?.cancel()
            logView.showMessage(MyMessageBundle.message("actions.log.unfinished"))
            return
        }
        val shown = logShown
        logShown = job.id to step
        if (shown?.first == job.id) {
            if (step != null && step != shown.second && logView.shown != null) logView.reveal(step)
            return
        }
        logLoad?.cancel()
        logView.showMessage(MyMessageBundle.message("actions.log.loading"))
        logLoad = scope.launch(Dispatchers.EDT) {
            try {
                val (_, log) = project.service<JobLogStore>().read(api, repo, job.id, job)
                if (logShown?.first != job.id) return@launch
                logView.show(log)
                logShown?.second?.let(logView::reveal)
            } catch (e: GitHubApiException) {
                if (logShown?.first != job.id) return@launch
                logShown = null
                logView.showMessage(MyMessageBundle.message("actions.log.failed.detail", job.name, e.error.toUserMessage()))
            }
        }
    }

    /** The job's log in a read-only editor tab. */
    private fun showLog(job: WorkflowJob) {
        val repo = repo ?: return
        val api = api ?: return
        logJob?.cancel()
        logJob = scope.launch(Dispatchers.EDT) {
            jobsTree.setPaintBusy(true)
            try {
                JobLogs.open(project, api, repo, job.id, job.name)
            } finally {
                jobsTree.setPaintBusy(false)
            }
        }
    }

    /** "Run Workflow…": the workflows that run by hand, then [RunWorkflowDialog] for the chosen one. */
    private fun chooseWorkflow(owner: JComponent) {
        val repo = repo ?: return
        val api = api ?: return
        scope.launch(Dispatchers.EDT) {
            val workflows = try {
                withContext(Dispatchers.Default) { api.workflows(repo) }.filter { it.active }
            } catch (e: GitHubApiException) {
                notifyFailure(project, MyMessageBundle.message("actions.run.failed.list"), e.error)
                return@launch
            }
            if (workflows.isEmpty()) {
                Messages.showInfoMessage(project, MyMessageBundle.message("actions.run.no.workflows"), MyMessageBundle.message("actions.run.workflow"))
                return@launch
            }
            ChooserPopups.singleSelect(owner, MyMessageBundle.message("actions.run.choose"), workflows, text = { plainForSwing(it.name) }) { workflow ->
                scope.launch(Dispatchers.EDT) { runWorkflow(repo, api, workflow) }
            }
        }
    }

    /** Reads the workflow on the shown branch (else the default branch), asks for its inputs, and starts it. */
    private suspend fun runWorkflow(repo: RepoCoordinates, api: ActionsApi, workflow: Workflow) {
        val loaded = try {
            withContext(Dispatchers.Default) {
                val branch = viewModel?.state?.value?.branch
                val onBranch = branch?.let { api.fileText(repo, workflow.path, it) }?.let { branch to it }
                onBranch ?: api.defaultBranch(repo).let { default -> default to api.fileText(repo, workflow.path, default) }
            }
        } catch (e: GitHubApiException) {
            notifyFailure(project, MyMessageBundle.message("actions.run.failed.read", workflow.name), e.error)
            return
        }
        val (ref, text) = loaded
        val inputs = text?.let(WorkflowInputs::parse)
        if (inputs == null) {
            Messages.showInfoMessage(project, MyMessageBundle.message("actions.run.not.dispatchable", workflow.name, ref), MyMessageBundle.message("actions.run.workflow"))
            return
        }
        val branches = project.service<GitHubRepoContext>().gitRemoteFor(repo)?.let { (gitRepo, remote) ->
            gitRepo.branches.remoteBranches.filter { it.remote == remote }.map { it.nameForRemoteOperations }.filter { it != "HEAD" }.sorted()
        }.orEmpty()
        val dialog = RunWorkflowDialog(project, workflow, branches, ref, inputs)
        if (!dialog.showAndGet()) return
        try {
            withContext(Dispatchers.Default) { api.dispatch(repo, workflow.id, dialog.branch, WorkflowInputs.toSend(inputs, dialog.values)) }
        } catch (e: GitHubApiException) {
            notifyFailure(project, MyMessageBundle.message("actions.run.failed", workflow.name), e.error)
            return
        }
        // GitHub creates the run a moment after accepting the request.
        delay(RUN_START_DELAY)
        viewModel?.refresh()
    }

    private fun runActions() = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("actions.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = viewModel != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                viewModel?.refresh()
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("actions.run.workflow"), null, AllIcons.Actions.Execute) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = viewModel != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                val owner = e.inputEvent?.component as? JComponent ?: list
                chooseWorkflow(owner)
            }
        })
        addSeparator()
        add(runAction("actions.rerun", AllIcons.Actions.Rerun, { it.state.finished }) { viewModel?.rerun(it.id, failedOnly = false) })
        add(runAction("actions.rerun.failed.jobs", AllIcons.RunConfigurations.RerunFailedTests,
            { it.state == RunState.FAILURE || it.state == RunState.CANCELLED }) { viewModel?.rerun(it.id, failedOnly = true) })
        add(runAction("actions.cancel", AllIcons.Actions.Suspend, { !it.state.finished }) { viewModel?.cancel(it.id) })
        addSeparator()
        add(runAction("actions.trends.show", AllIcons.Actions.ProfileCPU, { it.workflowId != 0L }) { run ->
            repo?.let { WorkflowTrendsOpener.open(project, it, run.workflowId, run.workflow, viewModel?.state?.value?.shownBranch) }
        })
        add(runAction("actions.browser", AllIcons.General.Web, { true }) { BrowserUtil.browse(it.url) })
    }

    private fun runAction(key: String, icon: Icon, enabled: (WorkflowRun) -> Boolean, perform: (WorkflowRun) -> Unit) =
        object : DumbAwareAction(MyMessageBundle.message(key), null, icon) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = list.selectedValue?.let(enabled) == true
            }
            override fun actionPerformed(e: AnActionEvent) {
                list.selectedValue?.let(perform)
            }
        }

    private fun jobActions() = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("actions.log"), null, AllIcons.Actions.ShowAsTree) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selectedJob()?.state?.finished == true
            }
            override fun actionPerformed(e: AnActionEvent) {
                selectedJob()?.let(::showLog)
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("actions.browser"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selectedJob()?.url?.isNotEmpty() == true
            }
            override fun actionPerformed(e: AnActionEvent) {
                selectedJob()?.url?.let(BrowserUtil::browse)
            }
        })
    }

    /** An archive, the artifact's name (grey once expired), its size and when it expires. */
    private class ArtifactRenderer : ColoredListCellRenderer<Artifact>() {
        override fun customizeCellRenderer(list: JList<out Artifact>, value: Artifact?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            icon = AllIcons.FileTypes.Archive
            append(plainForSwing(value.name), if (value.expired) SimpleTextAttributes.GRAYED_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
            append("   ${ArtifactDownloads.sizeText(value.sizeInBytes)}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            val expiry = if (value.expired) MyMessageBundle.message("actions.artifacts.expired")
            else value.expiresAt?.let { MyMessageBundle.message("actions.artifacts.expires", DateFormats.texts.prettyDateTime(it)) }
            expiry?.let { append("   $it", if (value.expired) SimpleTextAttributes.ERROR_ATTRIBUTES else SimpleTextAttributes.GRAYED_ATTRIBUTES) }
        }
    }

    /** State icon, title, then the workflow and number, branch, event, actor, time and duration in grey. */
    private class RunRenderer : ColoredListCellRenderer<WorkflowRun>() {
        override fun customizeCellRenderer(list: JList<out WorkflowRun>, value: WorkflowRun?, index: Int, selected: Boolean, hasFocus: Boolean) {
            value ?: return
            icon = stateIcon(value.state)
            border = JBUI.Borders.empty(3, 4)
            append(plainForSwing(value.title))
            val attempt = if (value.attempt > 1) MyMessageBundle.message("actions.attempt", value.attempt) else ""
            val parts = listOfNotNull(
                "${plainForSwing(value.workflow)} #${value.number}$attempt",
                value.branch?.let(::plainForSwing),
                value.event,
                value.actor?.let(::plainForSwing),
                DateFormats.texts.prettyDateTime(value.createdAt),
                RunState.duration(value.startedAt, if (value.state.finished) value.updatedAt else Instant.now()),
            )
            append("   " + parts.joinToString(" · "), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            toolTipText = stateText(value.state)
        }
    }

    private class JobRenderer : ColoredTreeCellRenderer() {
        override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
            when (val item = (value as? DefaultMutableTreeNode)?.userObject) {
                is WorkflowJob -> {
                    icon = stateIcon(item.state)
                    append(plainForSwing(item.name))
                    RunState.duration(item.startedAt, item.completedAt ?: if (item.state.finished) null else Instant.now())
                        ?.let { append("   $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                }
                is WorkflowStep -> {
                    icon = stateIcon(item.state)
                    append(plainForSwing(item.name), if (item.state == RunState.SKIPPED) SimpleTextAttributes.GRAYED_ATTRIBUTES else SimpleTextAttributes.REGULAR_ATTRIBUTES)
                    RunState.duration(item.startedAt, item.completedAt)?.let { append("   $it", SimpleTextAttributes.GRAYED_ATTRIBUTES) }
                }
            }
        }
    }

    companion object {
        private const val PLACE = "GHInPlace.Actions"
        private const val ARTIFACTS_TAB = 3
        private const val TIMELINE_TAB = 1
        private val RUN_START_DELAY = kotlin.time.Duration.parse("3s")

        fun stateIcon(state: RunState): Icon = when (state) {
            RunState.QUEUED -> AllIcons.RunConfigurations.TestNotRan
            RunState.WAITING -> AllIcons.RunConfigurations.TestPaused
            RunState.IN_PROGRESS -> AnimatedIcon.Default.INSTANCE
            RunState.SUCCESS -> AllIcons.RunConfigurations.TestPassed
            RunState.FAILURE -> AllIcons.RunConfigurations.TestError
            RunState.CANCELLED -> AllIcons.RunConfigurations.TestTerminated
            RunState.SKIPPED -> AllIcons.RunConfigurations.TestIgnored
            RunState.NEUTRAL -> AllIcons.RunConfigurations.TestUnknown
        }

        fun stateText(state: RunState): String = MyMessageBundle.message("actions.state.${state.name.lowercase()}")
    }
}
