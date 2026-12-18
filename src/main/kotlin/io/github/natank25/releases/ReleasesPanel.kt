package io.github.natank25.releases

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
import com.intellij.openapi.ui.Messages
import com.intellij.ui.CollectionListModel
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.OnePixelSplitter
import com.intellij.ui.PopupHandler
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.ReleasesApi
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Release
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.pullrequests.detail.NumberLinks
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.LiveRefresh
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.RightClickSelection
import io.github.natank25.ui.ScrollablePanel
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JList
import javax.swing.ListSelectionModel

/**
 * The "GitHub Releases" tool window: the selected repository's releases, newest first, and the selected one's notes.
 * "Draft New Release" opens [DraftReleaseDialog]; drafts can be published or deleted.
 */
class ReleasesPanel(private val project: Project, private val scope: CoroutineScope) : BorderLayoutPanel() {
    private var repo: RepoCoordinates? = null
    private var api: ReleasesApi? = null
    private var viewModel: ReleasesViewModel? = null
    private var viewModelScope: CoroutineScope? = null
    private var updating = false

    private val model = CollectionListModel<Release>()
    private var latestId: Long? = null
    val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        cellRenderer = ReleaseRenderer()
    }
    private val header = JBLabel().apply { border = JBUI.Borders.empty(8, 12, 4, 12) }
    private val details = JBLabel().apply {
        foreground = NamedColorUtil.getInactiveTextColor()
        border = JBUI.Borders.empty(0, 12, 8, 12)
    }
    private var notes: MarkdownPane? = null
    private val notesHolder = BorderLayoutPanel().apply { border = JBUI.Borders.empty(0, 12, 12, 12) }
    private val errorLabel = JBLabel().apply {
        foreground = NamedColorUtil.getErrorForeground()
        border = JBUI.Borders.empty(0, 8, 4, 8)
        isVisible = false
    }

    init {
        val group = actions()
        val toolbar = ActionManager.getInstance().createActionToolbar(PLACE, group, true).apply { targetComponent = this@ReleasesPanel }
        addToTop(BorderLayoutPanel().apply {
            addToCenter(toolbar.component)
            addToBottom(errorLabel)
        })
        val right = ScrollablePanel(com.intellij.ui.components.panels.VerticalLayout(0)).apply {
            add(header.apply { alignmentX = LEFT_ALIGNMENT })
            add(details.apply { alignmentX = LEFT_ALIGNMENT })
            add(notesHolder.apply { alignmentX = LEFT_ALIGNMENT })
        }
        addToCenter(OnePixelSplitter(false, 0.35f).apply {
            firstComponent = JBScrollPane(list).apply { border = JBUI.Borders.empty() }
            secondComponent = JBScrollPane(right).apply { border = JBUI.Borders.empty() }
        })
        list.addListSelectionListener { e -> if (!e.valueIsAdjusting && !updating) viewModel?.select(list.selectedValue?.id) }
        list.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (e.clickCount == 2 && e.button == MouseEvent.BUTTON1) list.selectedValue?.let { BrowserUtil.browse(it.url) }
            }
        })
        RightClickSelection.install(list)
        PopupHandler.installPopupMenu(list, group, PLACE)
        LiveRefresh.install(this, scope) { viewModel?.refreshQuietly() }
        scope.launch(Dispatchers.EDT) { project.service<GitHubRepoContext>().selected.collect(::showRepository) }
    }

    private fun showRepository(newRepo: RepoCoordinates?) {
        viewModelScope?.cancel()
        viewModel = null
        api = null
        repo = newRepo
        model.removeAll()
        showRelease(null)
        if (newRepo == null) {
            list.emptyText.text = MyMessageBundle.message("list.no.repository")
            return
        }
        val childScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        val releasesApi = ReleasesApi(GitHubRestClient(newRepo.server, token = { project.service<GitHubAuthService>().token(newRepo.server) }))
        val vm = ReleasesViewModel(childScope, object : ReleasesSource {
            override suspend fun releases() = releasesApi.releases(newRepo)
            override suspend fun publish(releaseId: Long) {
                releasesApi.publish(newRepo, releaseId)
            }
            override suspend fun delete(releaseId: Long) = releasesApi.delete(newRepo, releaseId)
        })
        api = releasesApi
        viewModel = vm
        viewModelScope = childScope
        childScope.launch(Dispatchers.EDT) { vm.state.collect(::render) }
        childScope.launch(Dispatchers.EDT) {
            vm.failures.collect { failure ->
                val key = if (failure.action == ReleaseAction.PUBLISH) "releases.publish.failed" else "releases.delete.failed"
                notifyFailure(project, MyMessageBundle.message(key), failure.error)
            }
        }
        vm.refresh()
    }

    private fun render(state: ReleasesState) {
        updating = true
        try {
            latestId = ReleaseVersions.latest(state.releases)?.id
            if (model.items != state.releases) model.replaceAll(state.releases)
            val index = state.releases.indexOfFirst { it.id == state.selectedId }
            if (index >= 0) list.selectedIndex = index else list.clearSelection()
            list.setPaintBusy(state.loading)
            list.emptyText.text = when {
                state.error != null -> state.error.toUserMessage()
                !state.loaded -> MyMessageBundle.message("releases.loading")
                else -> MyMessageBundle.message("releases.empty")
            }
            errorLabel.text = state.error?.takeIf { state.releases.isNotEmpty() }?.toUserMessage().orEmpty()
            errorLabel.isVisible = errorLabel.text.isNotEmpty()
            showRelease(state.selected)
        } finally {
            updating = false
        }
    }

    private var shown: Release? = null

    private fun showRelease(release: Release?) {
        if (release == shown && notes != null) return
        shown = release
        notesHolder.removeAll()
        notes = null
        if (release == null) {
            header.text = ""
            details.text = ""
        } else {
            header.text = plainForSwing(release.title)
            header.font = JBUI.Fonts.label().biggerOn(3f).asBold()
            header.icon = AllIcons.Nodes.Tag
            details.text = detailsText(release)
            val repo = repo ?: return
            val pane = MarkdownPane(repo.server.webUrl.trimEnd('/') + "/", onIssueLink = { NumberLinks.open(project, scope, repo, it) })
            pane.setMarkdown(release.body.ifBlank { MyMessageBundle.message("releases.no.notes") })
            notes = pane
            notesHolder.addToCenter(pane)
        }
        notesHolder.revalidate()
        notesHolder.repaint()
    }

    private fun detailsText(release: Release): String {
        val parts = mutableListOf(plainForSwing(release.tag))
        parts += when (val published = release.publishedAt) {
            null -> MyMessageBundle.message("releases.draft.created", DateFormats.texts.prettyDateTime(release.createdAt))
            else -> MyMessageBundle.message("releases.published", DateFormats.texts.prettyDateTime(published))
        }
        release.author?.let { parts += MyMessageBundle.message("releases.by", plainForSwing(it)) }
        return parts.joinToString(" · ")
    }

    /** Opens the draft dialog with the next tag, the branches and tags, after reading what it needs. */
    private fun draftNew() {
        val repo = repo ?: return
        val api = api ?: return
        val releases = viewModel?.state?.value?.releases.orEmpty()
        scope.launch(Dispatchers.EDT) {
            val (tags, defaultBranch) = try {
                withContext(Dispatchers.Default) {
                    val tags = async { api.tags(repo) }
                    val default = async { api.defaultBranch(repo) }
                    tags.await() to default.await()
                }
            } catch (e: GitHubApiException) {
                notifyFailure(project, MyMessageBundle.message("releases.draft.failed.read"), e.error)
                return@launch
            }
            val previous = ReleaseVersions.latest(releases)?.tag ?: tags.firstOrNull()
            val branches = project.service<GitHubRepoContext>().gitRemoteFor(repo)?.let { (gitRepo, remote) ->
                gitRepo.branches.remoteBranches.filter { it.remote == remote }.map { it.nameForRemoteOperations }.filter { it != "HEAD" }.sorted()
            }.orEmpty()
            DraftReleaseDialog(project, scope, repo, api, ReleaseVersions.next(previous), branches, defaultBranch, tags, previous) { created ->
                viewModel?.created(created)
            }.show()
        }
    }

    private fun selected(): Release? = list.selectedValue

    private fun actions() = DefaultActionGroup().apply {
        add(object : DumbAwareAction(MyMessageBundle.message("releases.draft.new"), null, AllIcons.General.Add) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = api != null
            }
            override fun actionPerformed(e: AnActionEvent) = draftNew()
        })
        add(object : DumbAwareAction(MyMessageBundle.message("releases.publish"), null, AllIcons.Actions.Upload) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selected()?.draft == true
            }
            override fun actionPerformed(e: AnActionEvent) {
                val release = selected() ?: return
                val ok = Messages.showYesNoDialog(project, MyMessageBundle.message("releases.publish.confirm", plainForSwing(release.title)),
                    MyMessageBundle.message("releases.publish"), Messages.getQuestionIcon())
                if (ok == Messages.YES) viewModel?.publish(release.id)
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("releases.delete"), null, AllIcons.General.Delete) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selected() != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                val release = selected() ?: return
                val ok = Messages.showYesNoDialog(project, MyMessageBundle.message("releases.delete.confirm", plainForSwing(release.title)),
                    MyMessageBundle.message("releases.delete"), Messages.getWarningIcon())
                if (ok == Messages.YES) viewModel?.delete(release.id)
            }
        })
        addSeparator()
        add(object : DumbAwareAction(MyMessageBundle.message("releases.open.browser"), null, AllIcons.General.Web) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun update(e: AnActionEvent) {
                e.presentation.isEnabled = selected() != null
            }
            override fun actionPerformed(e: AnActionEvent) {
                selected()?.let { BrowserUtil.browse(it.url) }
            }
        })
        add(object : DumbAwareAction(MyMessageBundle.message("releases.refresh"), null, AllIcons.Actions.Refresh) {
            override fun getActionUpdateThread() = ActionUpdateThread.EDT
            override fun actionPerformed(e: AnActionEvent) {
                viewModel?.refresh()
            }
        })
    }

    private inner class ReleaseRenderer : ColoredListCellRenderer<Release>() {
        override fun customizeCellRenderer(list: JList<out Release>, value: Release, index: Int, selected: Boolean, hasFocus: Boolean) {
            icon = AllIcons.Nodes.Tag
            append(plainForSwing(value.title), SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
            if (value.title != value.tag) append("  " + plainForSwing(value.tag), SimpleTextAttributes.GRAYED_ATTRIBUTES)
            when {
                value.draft -> append("  " + MyMessageBundle.message("releases.badge.draft"), SimpleTextAttributes.ERROR_ATTRIBUTES)
                value.prerelease -> append("  " + MyMessageBundle.message("releases.badge.prerelease"), SimpleTextAttributes.GRAY_ITALIC_ATTRIBUTES)
                value.id == latestId -> append("  " + MyMessageBundle.message("releases.badge.latest"),
                    SimpleTextAttributes(SimpleTextAttributes.STYLE_BOLD, JBUI.CurrentTheme.Link.Foreground.ENABLED))
            }
            append("  " + DateFormats.texts.prettyDate(value.publishedAt ?: value.createdAt), SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
        }
    }

    companion object {
        private const val PLACE = "GHInPlace.Releases"
    }
}
