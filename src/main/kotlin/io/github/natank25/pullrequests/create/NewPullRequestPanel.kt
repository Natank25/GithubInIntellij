package io.github.natank25.pullrequests.create

import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.ActionUiKind
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import io.github.natank25.ui.GHInPlaceIcons
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import git4idea.repo.GitRepository
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.MilestoneChange
import io.github.natank25.api.model.NewPullRequest
import io.github.natank25.api.model.PullRequestCreateInfo
import io.github.natank25.api.model.PullRequestTemplate
import io.github.natank25.api.model.Team
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.vcs.IssueBranches
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import io.github.natank25.pullrequests.review.GitCliRunner
import io.github.natank25.pullrequests.review.GitRunner
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/**
 * The "New Pull Request" tab: base branch (the default first), the checked-out branch as head with what stands in
 * the way (not pushed, unpushed commits, behind its remote; "Push…" opens the IDE's push dialog), title and
 * description (pre-filled, see [PullRequestPrefill]), draft, reviewers, labels, assignees, milestone, and the commits
 * it will contain. A tab rather than a dialog, so the description's Markdown preview works.
 */
class NewPullRequestPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val file: NewPullRequestVirtualFile,
    private val disposable: Disposable,
) : BorderLayoutPanel() {
    private val repo: RepoCoordinates = file.repo
    private val repository = project.service<PullRequestsRepository>()
    private val issues get() = project.service<IssuesRepository>()
    private val text = PullRequestText()

    private val placeholder = JBPanelWithEmptyText().apply { emptyText.text = MyMessageBundle.message("pr.create.loading") }
    private val baseCombo = ComboBox<String>()
    private val templateCombo = ComboBox<PullRequestTemplate?>()
    private val headLabel = JBLabel()
    /** The head branch of the pull request the checked-out branch sits on, once found. */
    private var stackedHead: String? = null

    /** "On top of #12 …: Use 'feature-a' as Base", for a stacked branch. */
    private val stackHint = JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
        isOpaque = false
        isVisible = false
    }
    private val warnings = JPanel(VerticalLayout(JBUI.scale(2))).apply { isOpaque = false }
    private val titleField = JBTextField()
    private val bodyEditor = MarkdownEditor(project, disposable, initialText = "", fileName = "pull-request.md")
    private val draftBox = JBCheckBox(MyMessageBundle.message("pr.create.draft"))
    private val reviewersLink = ActionLink("") { pickReviewers(it.source as JComponent) }
    private val labelsLink = ActionLink("") { pickLabels(it.source as JComponent) }
    private val assigneesLink = ActionLink("") { pickAssignees(it.source as JComponent) }
    private val milestoneLink = ActionLink("") { pickMilestone(it.source as JComponent) }
    private val commitsPanel = JPanel(VerticalLayout(JBUI.scale(2))).apply { isOpaque = false }
    private val createButton = JButton(MyMessageBundle.message("pr.create.ok"))
    private val errorLabel = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground() }

    private var info: PullRequestCreateInfo? = null
    private var head: HeadState? = null
    private var reviewers: List<ReviewerChoice> = emptyList()
    private var labels: List<Label> = emptyList()
    private var assignees: List<Actor> = emptyList()
    private var milestone: Milestone? = null
    private var updatingFields = false
    private val headChanges = MutableStateFlow(0)

    val preferredFocus: JComponent get() = titleField

    private data class ReviewerChoice(val id: String, val name: String, val isTeam: Boolean)

    init {
        addToCenter(placeholder)
        titleField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: javax.swing.event.DocumentEvent) {
                if (!updatingFields) text.title = titleField.text
                updateCreateButton()
            }
        })
        bodyEditor.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (!updatingFields) text.body = bodyEditor.text
            }
        })
        baseCombo.addActionListener {
            stackHint.isVisible = stackedHead != null && baseCombo.item != stackedHead
            if (!updatingFields) headChanges.update { it + 1 }
        }
        templateCombo.addActionListener { if (!updatingFields) refill() }
        templateCombo.renderer = object : ColoredListCellRenderer<PullRequestTemplate?>() {
            override fun customizeCellRenderer(list: JList<out PullRequestTemplate?>, value: PullRequestTemplate?, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value?.filename ?: MyMessageBundle.message("issue.create.template.none"))
            }
        }
        createButton.addActionListener { create() }
        refreshPickers()

        project.messageBus.connect(disposable).subscribe(GitRepository.GIT_REPO_CHANGE, git4idea.repo.GitRepositoryChangeListener {
            headChanges.update { it + 1 }
        })
        scope.launch { load() }
    }

    private suspend fun load() {
        val loaded = try {
            repository.createInfo(repo)
        } catch (e: GitHubApiException) {
            withContext(Dispatchers.EDT) { placeholder.emptyText.setText(e.error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES) }
            return
        }
        val (gitRepo, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo) ?: run {
            withContext(Dispatchers.EDT) {
                placeholder.emptyText.setText(MyMessageBundle.message("pr.files.no.clone", repo.fullName), SimpleTextAttributes.ERROR_ATTRIBUTES)
            }
            return
        }
        withContext(Dispatchers.EDT) {
            info = loaded
            updatingFields = true
            val branches = gitRepo.branches.remoteBranches.filter { it.remote == remote }.map { it.nameForRemoteOperations }
                .filter { it != "HEAD" }
            val default = loaded.defaultBranch
            (listOfNotNull(default) + branches.filter { it != default }.sorted()).forEach(baseCombo::addItem)
            default?.let { baseCombo.selectedItem = it }
            templateCombo.addItem(null)
            loaded.templates.forEach(templateCombo::addItem)
            if (loaded.templates.isNotEmpty()) templateCombo.selectedItem = loaded.templates.first()
            updatingFields = false
            remove(placeholder)
            addToCenter(form(loaded))
            revalidate()
            repaint()
        }
        scope.launch { suggestStackedBase(gitRepo, remote) }
        headChanges.collectLatest {
            val state = withContext(Dispatchers.IO) { headState(gitRepo, remote.name) }
            withContext(Dispatchers.EDT) {
                head = state
                showHead(state)
                refill()
            }
        }
    }

    private fun form(info: PullRequestCreateInfo): JComponent {
        val content = panel {
            row(MyMessageBundle.message("pr.create.base")) { cell(baseCombo) }
            row("") { cell(stackHint) }
            row(MyMessageBundle.message("pr.create.head")) { cell(headLabel) }
            row("") { cell(warnings).align(AlignX.FILL) }
            if (info.templates.size > 1) row(MyMessageBundle.message("issue.create.template")) { cell(templateCombo) }
            row(MyMessageBundle.message("pr.create.title.label")) { cell(titleField).align(AlignX.FILL) }
            row { cell(bodyEditor.component).align(Align.FILL) }.resizableRow()
            row { cell(draftBox) }
            row(MyMessageBundle.message("pr.detail.sidebar.reviewers") + ":") { cell(reviewersLink) }
            row(MyMessageBundle.message("issue.detail.sidebar.labels") + ":") { cell(labelsLink) }
            row(MyMessageBundle.message("filter.assignee") + ":") { cell(assigneesLink) }
            row(MyMessageBundle.message("issue.filter.milestone") + ":") { cell(milestoneLink) }
            row(MyMessageBundle.message("pr.create.commits")) { cell(commitsPanel).align(AlignX.FILL) }
            row {
                cell(createButton)
                link(MyMessageBundle.message("pr.create.cancel")) { FileEditorManager.getInstance(project).closeFile(file) }
                cell(errorLabel)
            }
        }.apply {
            border = JBUI.Borders.empty(12, 16)
            bodyEditor.component.preferredSize = JBUI.size(700, 300)
        }
        return JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            .apply { border = JBUI.Borders.empty() }
    }

    /** Offers the branch of the viewer's open pull request that the checked-out branch sits on as the base. */
    private suspend fun suggestStackedBase(gitRepo: GitRepository, remote: git4idea.repo.GitRemote) {
        val pullRequests = try {
            repository.searchPullRequests(repo, StackedBase.searchQuery(repo)).items
        } catch (_: GitHubApiException) {
            return
        }
        val remoteBranches = gitRepo.branches.remoteBranches.filter { it.remote == remote }.map { it.nameForRemoteOperations }.toSet()
        val below = withContext(Dispatchers.IO) {
            StackedBase.find(GitCliRunner(project, gitRepo, remote), remote.name, gitRepo.currentBranchName, remoteBranches, pullRequests)
        } ?: return
        withContext(Dispatchers.EDT) {
            stackedHead = below.headRefName
            stackHint.removeAll()
            stackHint.add(JBLabel(plainForSwing(MyMessageBundle.message("pr.create.stacked", below.number.toString(), below.title)),
                GHInPlaceIcons.forPullRequest(below.state, below.isDraft), JBLabel.LEADING))
            stackHint.add(ActionLink(plainForSwing(MyMessageBundle.message("pr.create.stacked.use", below.headRefName))) {
                baseCombo.selectedItem = below.headRefName
            })
            stackHint.isVisible = baseCombo.item != below.headRefName
            stackHint.revalidate()
        }
    }

    /** Reads the checked-out branch: its upstream, how far it is from it, and its commits not on the base. */
    private suspend fun headState(gitRepo: GitRepository, baseRemote: String): HeadState {
        val (_, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo) ?: return HeadState(null, null, null, 0, 0, emptyList())
        val git: GitRunner = GitCliRunner(project, gitRepo, remote)
        val local = gitRepo.currentBranchName ?: return HeadState(null, null, null, 0, 0, emptyList())
        val track = gitRepo.getBranchTrackInfo(local)
        val upstreamOwner = track?.let { project.service<GitHubRepoContext>().repositoryForRemote(gitRepo, it.remote)?.owner }
        val (ahead, behind) = track?.let {
            val counts = git.run(GitRunner.Command.REV_LIST, listOf("--left-right", "--count", "${it.remoteBranch.nameForLocalOperations}...HEAD"))
            if (counts.success) BranchGitOutput.aheadBehind(counts.output) else null
        } ?: (0 to 0)
        val base = withContext(Dispatchers.EDT) { baseCombo.item }
        val commits = base?.let {
            val log = git.run(GitRunner.Command.LOG, BranchGitOutput.logArgs("$baseRemote/$it", "HEAD"))
            if (log.success) BranchGitOutput.commits(log.output) else emptyList()
        }.orEmpty()
        return HeadState(local, upstreamOwner, track?.remoteBranch?.nameForRemoteOperations, ahead, behind, commits)
    }

    private fun showHead(state: HeadState) {
        headLabel.text = plainForSwing(state.localBranch ?: MyMessageBundle.message("pr.create.detached"))
        headLabel.icon = AllIcons.Vcs.Branch
        warnings.removeAll()
        for (warning in state.warnings(baseCombo.item, repo.owner)) {
            val message = when (warning) {
                HeadWarning.DETACHED -> MyMessageBundle.message("pr.create.warning.detached")
                HeadWarning.NOT_PUSHED -> MyMessageBundle.message("pr.create.warning.not.pushed")
                HeadWarning.UNPUSHED_COMMITS -> MyMessageBundle.message("pr.create.warning.unpushed", state.ahead)
                HeadWarning.BEHIND_REMOTE -> MyMessageBundle.message("pr.create.warning.behind", state.behind)
                HeadWarning.NO_COMMITS -> MyMessageBundle.message("pr.create.warning.no.commits")
                HeadWarning.SAME_AS_BASE -> MyMessageBundle.message("pr.create.warning.same")
            }
            val blocking = warning in HeadState.BLOCKING
            warnings.add(BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(JBLabel(message, if (blocking) AllIcons.General.Error else AllIcons.General.Warning, JBLabel.LEADING))
                if (warning == HeadWarning.NOT_PUSHED || warning == HeadWarning.UNPUSHED_COMMITS) {
                    addToRight(ActionLink(MyMessageBundle.message("pr.create.push")) { push(it.source as JComponent) })
                }
            })
        }
        commitsPanel.removeAll()
        if (state.commits.isEmpty()) commitsPanel.add(JBLabel(MyMessageBundle.message("issue.detail.sidebar.none")).apply {
            foreground = NamedColorUtil.getInactiveTextColor()
        })
        state.commits.take(MAX_COMMITS).forEach { commit ->
            commitsPanel.add(JBLabel(plainForSwing("${commit.hash.take(7)}  ${commit.subject}"), AllIcons.Vcs.CommitNode, JBLabel.LEADING))
        }
        if (state.commits.size > MAX_COMMITS) commitsPanel.add(JBLabel(MyMessageBundle.message("pr.create.commits.more", state.commits.size - MAX_COMMITS)))
        warnings.revalidate()
        commitsPanel.revalidate()
        updateCreateButton()
        repaint()
    }

    private fun refill() {
        val state = head ?: return
        val closes = state.localBranch?.let { project.service<IssueBranches>().issueFor(repo, it) }
        text.refill(state.commits, state.localBranch.orEmpty(), (templateCombo.selectedItem as? PullRequestTemplate)?.body, closes)
        updatingFields = true
        if (titleField.text != text.title) titleField.text = text.title
        if (bodyEditor.text != text.body) bodyEditor.text = text.body
        updatingFields = false
        updateCreateButton()
    }

    private fun updateCreateButton() {
        val state = head
        createButton.isEnabled = state != null && info != null && titleField.text.isNotBlank() &&
            state.warnings(baseCombo.item, repo.owner).none { it in HeadState.BLOCKING }
    }

    /** The IDE's push dialog for the current branch; the form follows the push through the repository change event. */
    private fun push(owner: JComponent) {
        val action = ActionManager.getInstance().getAction("Vcs.Push") ?: return
        val event = AnActionEvent.createEvent(DataManager.getInstance().getDataContext(owner), action.templatePresentation.clone(),
            ActionPlaces.UNKNOWN, ActionUiKind.NONE, null)
        ActionUtil.performAction(action, event)
    }

    private fun create() {
        val info = info ?: return
        val state = head ?: return
        val headRef = state.headRefName(repo.owner) ?: return
        val base = baseCombo.item ?: return
        val draft = NewPullRequest(info.repositoryId, base, headRef, titleField.text.trim(), bodyEditor.text, draftBox.isSelected)
        val changes = IssueChanges(
            labelIds = labels.map { it.id }.takeIf { it.isNotEmpty() },
            assigneeIds = assignees.mapNotNull { it.id }.takeIf { it.isNotEmpty() },
            milestone = milestone?.let { MilestoneChange.Set(it.id) },
        ).takeIf { it.labelIds != null || it.assigneeIds != null || it.milestone != null }
        createButton.isEnabled = false
        errorLabel.text = ""
        scope.launch {
            try {
                val (pr, laterError) = repository.create(repo, draft, reviewers.filterNot { it.isTeam }.map { it.id },
                    reviewers.filter { it.isTeam }.map { it.id }, changes)
                withContext(Dispatchers.EDT) {
                    project.service<NewPullRequestFiles>().drop(repo)
                    FileEditorManager.getInstance(project).closeFile(file)
                    PullRequestEditorOpener.open(project, repo, pr.number)
                    laterError?.let { notifyFailure(project, MyMessageBundle.message("pr.create.partial", pr.number), it) }
                }
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) {
                    errorLabel.text = plainForSwing(e.error.toUserMessage())
                    updateCreateButton()
                }
            }
        }
    }

    private fun <T> withMetadata(load: suspend () -> T, show: (T) -> Unit) {
        scope.launch {
            try {
                val data = load()
                withContext(Dispatchers.EDT) { show(data) }
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) { errorLabel.text = plainForSwing(e.error.toUserMessage()) }
            }
        }
    }

    private fun pickReviewers(owner: JComponent) = withMetadata({
        coroutineScope {
            val users = async { issues.assignableUsers(repo) }
            val teams = async { repository.teams(repo) }
            users.await() to teams.await()
        }
    }) { (users: List<Actor>, teams: List<Team>) ->
        val me = info?.viewerLogin
        val choices = users.filter { it.id != null && it.login != me }.map { ReviewerChoice(it.id!!, it.login, false) } +
            teams.map { ReviewerChoice(it.id, "${repo.owner}/${it.slug}", true) }
        val chosenIds = reviewers.map { it.id }.toSet()
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("pr.detail.sidebar.reviewers"), choices,
            choices.filter { it.id in chosenIds }.toSet(), { it.name }) {
            reviewers = choices.filter { c -> c in it }
            refreshPickers()
        }
    }

    private fun pickLabels(owner: JComponent) = withMetadata({ issues.labels(repo) }) { all ->
        val byId = all.associateBy { it.id }
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("issue.detail.sidebar.labels"), all.map { it.id },
            labels.map { it.id }.toSet(), { byId.getValue(it).name }) { chosen ->
            labels = all.filter { it.id in chosen }
            refreshPickers()
        }
    }

    private fun pickAssignees(owner: JComponent) = withMetadata({ issues.assignableUsers(repo) }) { users ->
        val withIds = users.filter { it.id != null }
        val byId = withIds.associateBy { it.id!! }
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("filter.assignee"), withIds.map { it.id!! },
            assignees.mapNotNull { it.id }.toSet(), { byId.getValue(it).login }) { chosen ->
            assignees = withIds.filter { it.id in chosen }
            refreshPickers()
        }
    }

    private fun pickMilestone(owner: JComponent) = withMetadata({ issues.openMilestones(repo) }) { milestones ->
        val none = MyMessageBundle.message("issue.filter.no.milestone")
        val choices: List<Pair<Milestone?, String>> = listOf(null to none) + milestones.map { it to it.title }
        ChooserPopups.singleSelect(owner, MyMessageBundle.message("issue.filter.milestone"), choices, { it.second }) {
            milestone = it.first
            refreshPickers()
        }
    }

    private fun refreshPickers() {
        val none = MyMessageBundle.message("issue.create.picker.none")
        reviewersLink.text = plainForSwing(reviewers.joinToString(", ") { it.name }.ifEmpty { none })
        labelsLink.text = plainForSwing(labels.joinToString(", ") { it.name }.ifEmpty { none })
        assigneesLink.text = plainForSwing(assignees.joinToString(", ") { it.login }.ifEmpty { none })
        milestoneLink.text = plainForSwing(milestone?.title ?: none)
    }

    private companion object {
        const val MAX_COMMITS = 50
    }
}
