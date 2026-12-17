package io.github.natank25.pullrequests.review

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.vcs.changes.ui.ChangesBrowserNode
import com.intellij.openapi.vcs.changes.ui.VcsTreeModelData
import io.github.natank25.ui.notifyFailure
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vcs.changes.Change
import com.intellij.openapi.vcs.changes.actions.diff.ChangeDiffRequestProducer
import com.intellij.openapi.vcs.changes.ui.ChangeDiffRequestChain
import com.intellij.openapi.vcs.changes.ui.SimpleAsyncChangesBrowser
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import git4idea.changes.GitChangeUtils
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.plainForSwing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JComponent
import javax.swing.tree.TreeCellRenderer
import javax.swing.JPanel

/**
 * The "Files changed" tab: the pull request's changes from the local clone (fetched on demand), for all commits
 * or one, in the IDE's changes tree. Double-click or F4 opens the IDE's diff viewer.
 */
class PullRequestFilesPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val repo: RepoCoordinates,
    parent: Disposable,
) : BorderLayoutPanel() {

    private data class Choice(val scope: ChangesScope, val text: String)

    /** Diffs opened from here carry a [ReviewDiffInfo], so [ReviewDiffExtension] shows the threads in them. */
    private val browser: SimpleAsyncChangesBrowser = object : SimpleAsyncChangesBrowser(project, false, false) {
        override fun getDiffRequestProducer(userObject: Any): ChangeDiffRequestChain.Producer? {
            val change = userObject as? Change
            val info = change?.let(::diffInfo) ?: return super.getDiffRequestProducer(userObject)
            return ChangeDiffRequestProducer.create(project, change, mapOf(ReviewDiffInfo.KEY to info))
        }

        override fun createPopupMenuActions(): List<AnAction> =
            super.createPopupMenuActions() + Separator.getInstance() + viewedAction(true) + viewedAction(false)
    }

    private val outdated = OutdatedThreadsPanel(project, scope)

    /** The review state the tree shows: viewed files and open conversations per file. */
    private var reviewState = ReviewThreadsState()

    /** The repository root and scope of the changes on display. */
    private var shownRoot: String? = null
    private var shownScope: ChangesScope? = null
    private val commits = ComboBox<Choice>().apply {
        renderer = object : ColoredListCellRenderer<Choice>() {
            override fun customizeCellRenderer(list: JList<out Choice>, value: Choice?, index: Int, selected: Boolean, hasFocus: Boolean) {
                value?.let { append(plainForSwing(it.text)) }
            }
        }
    }
    private val status = JBLabel()
    private val retry = ActionLink(MyMessageBundle.message("list.retry")) { reload() }.apply { isVisible = false }
    private val submitReview = JButton(MyMessageBundle.message("pr.review.submit")).apply {
        isVisible = false
        addActionListener { showSubmitPopup() }
    }
    private var reviewJob: Job? = null

    private var detail: PullRequestDetail? = null
    /** The head, base and scope last loaded, so a refresh that changed nothing does not fetch again. */
    private var loadedKey: Triple<String, String, ChangesScope>? = null
    private var job: Job? = null
    private var filling = false

    /** Loading waits until the tab is first shown; git fetch is not free. */
    var active = false
        set(value) {
            field = value
            if (value) loadIfNeeded()
        }

    init {
        Disposer.register(parent) { browser.shutdown() }
        addToTop(BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(4, 8)
            addToLeft(commits)
            addToCenter(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0)).apply {
                isOpaque = false
                add(status)
                add(retry)
            })
            addToRight(submitReview)
        })
        // Conversations the diff cannot place: below the files, only when there are some.
        addToCenter(OnePixelSplitter(true, "GHInPlace.PullRequestFiles.Outdated", 0.7f).apply {
            firstComponent = browser
            secondComponent = outdated
        })
        outdated.isVisible = false
        // The tree's own renderer, followed by whether the file is viewed and its open conversations.
        val tree = browser.viewer
        val platformRenderer = tree.cellRenderer
        tree.cellRenderer = TreeCellRenderer { t, value, selected, expanded, leaf, row, hasFocus ->
            platformRenderer.getTreeCellRendererComponent(t, value, selected, expanded, leaf, row, hasFocus).also { component ->
                val progress = (value as? ChangesBrowserNode<*>)?.let(::progress) ?: return@also
                val text = component as? ColoredTreeCellRenderer
                    ?: UIUtil.findComponentOfType(component as? JComponent, ColoredTreeCellRenderer::class.java)
                    ?: return@also
                if (progress.open > 0) {
                    text.append("  " + MyMessageBundle.message("pr.files.open.conversations", progress.open), SimpleTextAttributes.GRAYED_ATTRIBUTES)
                }
                if (progress.viewed) text.append("  " + MyMessageBundle.message("pr.files.viewed"), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        commits.addActionListener { if (!filling) loadIfNeeded() }
    }

    /**
     * Threads sit on lines of the whole pull request's diff, so only that view gets them. GitHub names files by
     * their path in the repository, and a deleted file by its old path.
     */
    private fun diffInfo(change: Change): ReviewDiffInfo? {
        if (shownScope != ChangesScope.All) return null
        val path = path(change) ?: return null
        val detail = detail ?: return null
        return ReviewDiffInfo(repo, detail.pullRequest.number, path, detail.pullRequest.id, detail.headRefOid)
    }

    /** The file's path in the repository, as GitHub names it; a deleted file by its old path. */
    private fun path(change: Change): String? {
        val root = shownRoot ?: return null
        val file = (change.afterRevision ?: change.beforeRevision)?.file ?: return null
        return FileUtil.getRelativePath(root, file.path, '/')
    }

    /** Called with every loaded state of the pull request. */
    fun update(detail: PullRequestDetail) {
        if (this.detail?.pullRequest?.number != detail.pullRequest.number) followReview(detail.pullRequest.number)
        this.detail = detail
        val selected = (commits.selectedItem as? Choice)?.scope ?: ChangesScope.All
        val choices = listOf(Choice(ChangesScope.All, MyMessageBundle.message("pr.files.all.commits", detail.commitCount))) +
            detail.timeline.filterIsInstance<TimelineItem.Commit>().map { Choice(ChangesScope.Commit(it.oid), "${it.abbreviatedOid} ${it.headline}") }
        filling = true
        try {
            commits.removeAllItems()
            choices.forEach(commits::addItem)
            commits.selectedItem = choices.firstOrNull { it.scope == selected } ?: choices.first()
        } finally {
            filling = false
        }
        loadIfNeeded()
        showOutdated()
    }

    private fun showOutdated() {
        val pr = detail ?: return
        val threads = OutdatedThreadsPanel.outdated(reviewState.threads)
        outdated.isVisible = threads.isNotEmpty()
        if (threads.isEmpty()) return
        outdated.update(ReviewDiffInfo(repo, pr.pullRequest.number, "", pr.pullRequest.id, pr.headRefOid), threads)
    }

    /** "Submit Review", with the number of pending comments once there are some. */
    private fun followReview(number: Int) {
        reviewJob?.cancel()
        reviewJob = scope.launch(Dispatchers.EDT) {
            project.service<ReviewThreads>().state(repo, number).collect { state ->
                reviewState = state
                browser.viewer.repaint()
                showOutdated()
                submitReview.isVisible = state.loaded
                val count = state.pendingReview?.commentCount ?: 0
                submitReview.text = if (count > 0) MyMessageBundle.message("pr.review.submit.pending", count) else MyMessageBundle.message("pr.review.submit")
            }
        }
    }

    private class Progress(val viewed: Boolean, val open: Int)

    /** A file's or folder's state: viewed when all its files are, with their open conversations. */
    private fun progress(node: ChangesBrowserNode<*>): Progress? {
        if (!reviewState.loaded) return null
        val paths = VcsTreeModelData.allUnder(node).userObjects(Change::class.java).mapNotNull(::path).toSet()
        if (paths.isEmpty()) return null
        val open = reviewState.threads.count { !it.isResolved && it.path in paths }
        return Progress(paths.all { it in reviewState.viewedFiles }, open)
    }

    /** "Mark as Viewed" / "Mark as Not Viewed" for the selected files, as on GitHub. */
    private fun viewedAction(viewed: Boolean) = object : DumbAwareAction(
        MyMessageBundle.message(if (viewed) "pr.files.mark.viewed" else "pr.files.mark.not.viewed"),
    ) {
        private fun selectedPaths(): List<String> = VcsTreeModelData.selected(browser.viewer).userObjects(Change::class.java).mapNotNull(::path)

        override fun getActionUpdateThread() = ActionUpdateThread.EDT

        override fun update(e: AnActionEvent) {
            val paths = selectedPaths()
            e.presentation.isEnabledAndVisible = reviewState.loaded && detail != null &&
                paths.any { (it in reviewState.viewedFiles) != viewed }
        }

        override fun actionPerformed(e: AnActionEvent) {
            val pr = detail?.pullRequest ?: return
            val paths = selectedPaths().filter { (it in reviewState.viewedFiles) != viewed }
            scope.launch {
                project.service<ReviewThreads>().setViewed(repo, pr.number, pr.id, paths, viewed)
                    ?.let { notifyFailure(project, MyMessageBundle.message("pr.files.viewed.failed"), it) }
            }
        }
    }

    private fun showSubmitPopup() {
        val detail = detail ?: return
        val pr = detail.pullRequest
        val info = ReviewDiffInfo(repo, pr.number, "", pr.id, detail.headRefOid)
        val pending = project.service<ReviewThreads>().state(repo, pr.number).value.pendingReview
        SubmitReviewPopup.show(project, info, pr, detail.viewerIsAuthor, pending, submitReview)
    }

    private fun reload() {
        loadedKey = null
        loadIfNeeded()
    }

    private fun loadIfNeeded() {
        val detail = detail ?: return
        if (!active) return
        val changesScope = (commits.selectedItem as? Choice)?.scope ?: ChangesScope.All
        val key = Triple(detail.baseRefOid, detail.headRefOid, changesScope)
        if (key == loadedKey) return
        loadedKey = key
        job?.cancel()
        showStatus(MyMessageBundle.message("pr.files.loading"), error = false)
        job = scope.launch {
            val result = load(detail, changesScope)
            withContext(Dispatchers.EDT) {
                shownRoot = project.service<GitHubRepoContext>().gitRemoteFor(repo)?.first?.root?.path
                shownScope = changesScope
                show(result)
                // Loading the threads now means they are ready when a diff opens.
                if (result is ChangesResult.Loaded) project.service<ReviewThreads>().state(repo, detail.pullRequest.number)
            }
        }
    }

    private suspend fun load(detail: PullRequestDetail, changesScope: ChangesScope): ChangesResult<Change> {
        val (repository, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo) ?: return ChangesResult.NoLocalRepository
        val loader = PullRequestChangesLoader(GitCliRunner(project, repository, remote), remote.name) { from, to ->
            withContext(Dispatchers.IO) { GitChangeUtils.getDiff(repository, from, to, true)?.toList() ?: error("git diff $from $to failed") }
        }
        val pr = detail.pullRequest
        return loader.load(pr.number, pr.baseRefName, detail.baseRefOid, detail.headRefOid, changesScope)
    }

    private fun show(result: ChangesResult<Change>) {
        when (result) {
            is ChangesResult.Loaded -> {
                browser.setChangesToDisplay(result.changes)
                showStatus(MyMessageBundle.message("pr.files.count", result.changes.size), error = false)
            }
            ChangesResult.NoLocalRepository -> {
                browser.setChangesToDisplay(emptyList())
                showStatus(MyMessageBundle.message("pr.files.no.clone", repo.fullName), error = true)
            }
            is ChangesResult.Failed -> {
                browser.setChangesToDisplay(emptyList())
                loadedKey = null
                showStatus(MyMessageBundle.message("pr.files.failed", result.message), error = true)
                retry.isVisible = true
                return
            }
        }
        retry.isVisible = false
    }

    private fun showStatus(text: String, error: Boolean) {
        status.text = plainForSwing(text)
        status.foreground = if (error) NamedColorUtil.getErrorForeground() else NamedColorUtil.getInactiveTextColor()
        retry.isVisible = false
    }
}
