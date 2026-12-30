package io.github.natank25.pullrequests.detail

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.ReviewEvent
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.MilestoneChange
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.pullrequests.checkout.PullRequestCheckout
import io.github.natank25.pullrequests.edit.PullRequestAvailability
import io.github.natank25.pullrequests.edit.QueueAction
import com.intellij.ui.InplaceButton
import io.github.natank25.pullrequests.edit.PullRequestOperations
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.notifyFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import com.intellij.ide.ui.laf.darcula.ui.DarculaButtonUI
import java.util.Optional
import javax.swing.Box
import javax.swing.JButton
import io.github.natank25.api.model.Check
import io.github.natank25.api.model.CheckState
import io.github.natank25.api.model.PullRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.api.model.ReviewerState
import io.github.natank25.api.model.Reviewer
import io.github.natank25.api.model.PullRequestExtras
import io.github.natank25.api.model.MergeQueueInfo
import io.github.natank25.api.model.PullRequestStack
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.issues.detail.CommentComposer
import io.github.natank25.issues.detail.IssueEditorOpener
import io.github.natank25.issues.detail.TimelineViews
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.pullrequests.list.PullRequestDataKeys
import io.github.natank25.pullrequests.review.PullRequestFilesPanel
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.MarkdownRenderer
import io.github.natank25.ui.ScrollablePanel
import io.github.natank25.ui.plainForSwing
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import java.awt.datatransfer.StringSelection
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.ScrollPaneConstants

/**
 * One pull request in an editor tab: header, merge and checks status, description, the full timeline (comments,
 * reviews, commits, events), a sidebar (reviewers, assignees, labels, milestone, issues it closes) and a box to
 * comment or submit a review.
 */
class PullRequestDetailPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val file: PullRequestVirtualFile,
    /** Owns the embedded Markdown editors; the tab's [com.intellij.openapi.fileEditor.FileEditor]. */
    private val disposable: Disposable,
) : BorderLayoutPanel(), UiDataProvider {
    private val repo = file.repo
    private val repository = project.service<PullRequestsRepository>()
    private val userUrlPrefix = repo.server.webUrl.trimEnd('/') + "/"

    internal val viewModel = PullRequestDetailViewModel(scope, object : PullRequestDetailSource {
        override suspend fun load() = repository.pullRequestDetail(repo, file.number)
        override suspend fun addComment(pr: PullRequest, body: String) {
            repository.addComment(repo, pr, body)
        }
        override suspend fun updateComment(commentId: String, body: String) {
            repository.updateComment(repo, file.number, commentId, body)
        }
        override suspend fun deleteComment(commentId: String) = repository.deleteComment(repo, file.number, commentId)
        override suspend fun submitReview(pr: PullRequest, event: ReviewEvent, body: String) =
            repository.submitReview(repo, pr, event, body)
        override suspend fun extras(detail: PullRequestDetail): PullRequestExtras {
            val pr = detail.pullRequest
            val stack = optional { repository.stack(repo, pr.baseRefName, pr.headRefName) }
                ?.let { if (PullRequestAvailability.isSameRepository(detail, repo)) it else it.copy(above = emptyList()) }
            val queue = if (pr.state == PullRequestState.OPEN) optional { repository.mergeQueue(repo, pr.number) } else null
            return PullRequestExtras(stack, queue)
        }
        override suspend fun enqueue(detail: PullRequestDetail) = repository.enqueue(repo, detail.pullRequest, detail.headRefOid)
        override suspend fun dequeue(pr: PullRequest) = repository.dequeue(repo, pr)
        override suspend fun rerequestReview(pr: PullRequest, reviewer: Reviewer) = repository.rerequestReview(repo, pr, reviewer)

        /** Older servers lack some of these fields: leave the part out. */
        private suspend fun <T> optional(read: suspend () -> T): T? = try {
            read()
        } catch (_: GitHubApiException) {
            null
        }
    })

    private val views = TimelineViews(::newPane) { text -> MarkdownEditor(project, disposable, text) }
    private val content = ScrollablePanel(VerticalLayout(JBUI.scale(12))).apply { border = JBUI.Borders.empty(12, 16) }
    private val sidebar = ScrollablePanel(VerticalLayout(JBUI.scale(4))).apply { border = JBUI.Borders.empty(12) }
    private val placeholder = JBPanelWithEmptyText()
    private val reviewButtons = listOf(
        CommentComposer.Button(MyMessageBundle.message("pr.detail.review.request.changes"), needsText = true) { review(ReviewEvent.REQUEST_CHANGES, it) },
        CommentComposer.Button(MyMessageBundle.message("pr.detail.review.approve"), needsText = false) { review(ReviewEvent.APPROVE, it) },
    )
    private val composer = CommentComposer(project, disposable, reviewButtons, COMMENT_BOX_COLLAPSED, ::postComment)
    private val plainComposer = CommentComposer(project, disposable, collapseKey = COMMENT_BOX_COLLAPSED, onSubmit = ::postComment)
    private var rendered: PullRequestDetail? = null
    private var renderedExtras: PullRequestExtras? = null

    internal val files = PullRequestFilesPanel(project, scope, repo, disposable)

    /** "Conversation" (the timeline) and "Files changed". */
    private val tabs = JBTabbedPane().apply {
        addTab(MyMessageBundle.message("pr.tab.conversation"),
            JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
                .apply { border = JBUI.Borders.empty() })
        addTab(MyMessageBundle.message("pr.tab.files"), files)
        addChangeListener { files.active = selectedComponent === files }
    }

    val preferredFocus: JComponent get() = activeComposer.preferredFocus
    private val activeComposer: CommentComposer
        get() = if (rendered?.let(::canReview) == true) composer else plainComposer

    override fun uiDataSnapshot(sink: DataSink) {
        sink[IssueDataKeys.REPO] = repo
        sink[PullRequestDataKeys.PULL_REQUEST] = viewModel.state.value.detail?.pullRequest
    }

    init {
        addToCenter(placeholder)
        addToRight(JBScrollPane(sidebar, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER).apply {
            border = JBUI.Borders.customLineLeft(JBColor.border())
            preferredSize = JBUI.size(220, 0)
        })
        addToBottom(plainComposer)
        plainComposer.isEnabled = false

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        project.messageBus.connect(scope).subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { changedRepo, number ->
            if (changedRepo == repo && (number == null || number == file.number)) viewModel.refresh()
        })
    }

    /** The author asks reviewers again after changes; so may whoever may edit reviewers. */
    private fun canRerequest(detail: PullRequestDetail) = detail.pullRequest.state == PullRequestState.OPEN &&
        (detail.viewerIsAuthor || PullRequestAvailability.of(detail, repo).editMetadata)

    /** Runs a change; a failure is notified. */
    private fun change(action: suspend () -> io.github.natank25.api.GitHubApiError?) {
        scope.launch {
            action()?.let { error ->
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("pr.change.failed", file.number.toString()), error) }
            }
        }
    }

    /** Only someone other than the author can approve or request changes, and only while it is open. */
    private fun canReview(detail: PullRequestDetail) = !detail.viewerIsAuthor && detail.pullRequest.state == PullRequestState.OPEN

    private fun render(state: PullRequestDetailState) {
        val detail = state.detail
        if (detail == null) {
            showPlaceholder(state)
            return
        }
        if (detail != rendered || state.extras != renderedExtras) {
            val changed = detail != rendered
            rendered = detail
            renderedExtras = state.extras
            renderContent(detail, state.extras)
            renderSidebar(detail)
            if (changed) {
                file.pullRequest = detail.pullRequest
                FileEditorManagerEx.getInstanceEx(project).updateFilePresentation(file)
                showComposer(if (canReview(detail)) composer else plainComposer)
                files.update(detail)
            }
            if (tabs.parent !== this) {
                remove(placeholder)
                addToCenter(tabs)
                revalidate()
            }
        }
        showRefreshError(state)
    }

    private fun showComposer(target: CommentComposer) {
        val other = if (target === composer) plainComposer else composer
        if (other.parent === this) remove(other)
        if (target.parent !== this) addToBottom(target)
        target.isEnabled = true
        revalidate()
        repaint()
    }

    private fun showPlaceholder(state: PullRequestDetailState) {
        val text = placeholder.emptyText.clear()
        val error = state.error
        if (state.loading || error == null) {
            text.appendText(MyMessageBundle.message("pr.detail.loading"))
        } else {
            text.appendText(error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES)
            text.appendLine(MyMessageBundle.message("list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { viewModel.refresh() }
        }
        placeholder.repaint()
    }

    /** A failed reload keeps the loaded pull request on screen and shows the error above it. */
    private var errorBanner: JComponent? = null

    private fun showRefreshError(state: PullRequestDetailState) {
        errorBanner?.let(content::remove)
        errorBanner = state.error?.let { error ->
            BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(JBLabel(error.toUserMessage()).apply { foreground = NamedColorUtil.getErrorForeground() })
                addToRight(ActionLink(MyMessageBundle.message("list.retry")) { viewModel.refresh() })
            }.also { content.add(it, 0) }
        }
        content.revalidate()
        content.repaint()
    }

    private fun renderContent(detail: PullRequestDetail, extras: PullRequestExtras?) {
        val pr = detail.pullRequest
        content.removeAll()
        errorBanner = null
        content.add(header(detail))
        extras?.stack?.takeIf { !it.isEmpty }?.let { content.add(stackRow(it)) }
        statusBox(detail, extras?.mergeQueue)?.let(content::add)
        content.add(views.commentCard(pr.author, pr.createdAt, detail.bodyLastEditedAt, detail.body,
            MyMessageBundle.message("pr.detail.verb.opened"), TimelineViews.CommentActions(onSave = null, onDelete = null, url = pr.url)))
        for (item in detail.timeline) {
            val view = when (item) {
                is TimelineItem.Comment -> commentView(item)
                is TimelineItem.Review -> if (item.body.isNotBlank()) reviewCard(item) else views.eventRow(item, ::referenceLink)
                else -> views.eventRow(item, ::referenceLink)
            }
            view?.let(content::add)
        }
        content.revalidate()
        content.repaint()
    }

    private fun reviewCard(review: TimelineItem.Review): JComponent {
        val verb = views.reviewVerb(review.state) + if (review.codeCommentCount > 0) {
            " · " + MyMessageBundle.message("pr.event.review.code.comments", review.codeCommentCount)
        } else ""
        return views.commentCard(review.actor, review.createdAt, null, review.body, verb,
            TimelineViews.CommentActions(onSave = null, onDelete = null, url = review.url))
    }

    private fun commentView(item: TimelineItem.Comment): JComponent {
        val comment = item.comment
        val onSave: ((String, (String?) -> Unit) -> Unit)? = if (comment.viewerCanUpdate) { body, done ->
            scope.launch {
                val error = viewModel.updateComment(comment.id, body)
                withContext(Dispatchers.EDT) { done(error?.toUserMessage()) }
            }
        } else null
        val onDelete: (() -> Unit)? = if (comment.viewerCanDelete) {
            {
                val confirmed = MessageDialogBuilder.yesNo(
                    MyMessageBundle.message("issue.detail.comment.delete.title"),
                    MyMessageBundle.message("issue.detail.comment.delete.question"),
                ).ask(project)
                if (confirmed) scope.launch {
                    viewModel.deleteComment(comment.id)?.let { error ->
                        withContext(Dispatchers.EDT) { activeComposer.showError(error.toUserMessage()) }
                    }
                }
            }
        } else null
        return views.commentCard(comment.author, comment.createdAt, comment.lastEditedAt, comment.body,
            MyMessageBundle.message("issue.detail.verb.commented"), TimelineViews.CommentActions(onSave, onDelete, comment.url))
    }

    private fun header(detail: PullRequestDetail): JComponent {
        val pr = detail.pullRequest
        val titleArea = JTextArea(pr.title).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = JBFont.h2().asBold()
            border = JBUI.Borders.empty()
        }
        val subtitle = JBLabel(plainForSwing(subtitleText(detail)), GHInPlaceIcons.forPullRequest(pr.state, pr.isDraft), JBLabel.LEADING)
            .apply { foreground = NamedColorUtil.getInactiveTextColor() }
        return BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(titleArea)
            addToBottom(BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(4)
                addToCenter(subtitle)
                addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(10), 0)).apply {
                    isOpaque = false
                    add(ActionLink(MyMessageBundle.message("action.GHInPlace.PullRequest.Checkout.text")) {
                        PullRequestCheckout.checkOut(project, repo, detail)
                    })
                    PullRequestCheckout.checkWorktreeSupport(project, repo)
                    if (PullRequestCheckout.worktreesSupported != false) {
                        add(ActionLink(MyMessageBundle.message("action.GHInPlace.PullRequest.OpenInWorktree.text")) {
                            PullRequestCheckout.openInWorktree(project, repo, detail)
                        })
                    }
                    add(ActionLink(MyMessageBundle.message("pr.detail.copy.branch")) {
                        CopyPasteManager.getInstance().setContents(StringSelection(pr.headRefName))
                    })
                    add(ActionLink(MyMessageBundle.message("list.action.refresh")) { viewModel.refresh() })
                    add(ActionLink(MyMessageBundle.message("action.GHInPlace.PullRequest.OpenInBrowser.text")) { BrowserUtil.browse(pr.url) })
                })
            })
        }
    }

    private fun subtitleText(detail: PullRequestDetail): String {
        val pr = detail.pullRequest
        val state = when {
            pr.state == PullRequestState.MERGED -> MyMessageBundle.message("pr.filter.state.merged")
            pr.state == PullRequestState.CLOSED -> MyMessageBundle.message("filter.state.closed")
            pr.isDraft -> MyMessageBundle.message("pr.draft")
            else -> MyMessageBundle.message("filter.state.open")
        }
        val author = pr.author?.login ?: MyMessageBundle.message("issue.author.ghost")
        val key = if (pr.state == PullRequestState.MERGED) "pr.detail.subtitle.merged" else "pr.detail.subtitle"
        return MyMessageBundle.message(key, state, pr.number, author, detail.commitCount, pr.baseRefName, pr.headLabel)
    }

    /** "Stacked on #12 Title" and "#15 Title is stacked on this", each opening its tab. */
    private fun stackRow(stack: PullRequestStack): JComponent = JPanel(VerticalLayout(JBUI.scale(2))).apply {
        isOpaque = false
        fun row(key: String, items: List<io.github.natank25.api.model.StackedPullRequest>) {
            if (items.isEmpty()) return
            add(JPanel(FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(JBLabel(MyMessageBundle.message(key), AllIcons.Vcs.Branch, JBLabel.LEADING).apply { foreground = NamedColorUtil.getInactiveTextColor() })
                items.forEach { item ->
                    add(ActionLink(plainForSwing("#${item.number} ${item.title}")) { PullRequestEditorOpener.open(project, repo, item.number) }.apply {
                        icon = GHInPlaceIcons.forPullRequest(PullRequestState.OPEN, item.isDraft)
                    })
                }
            })
        }
        row("pr.stack.below", stack.below)
        row("pr.stack.above", stack.above)
    }

    /** Merge state, the merge queue, then the checks of the head commit, each with a link to its details, then what can be done. */
    private fun statusBox(detail: PullRequestDetail, queue: MergeQueueInfo?): JComponent? {
        val merge = PullRequestStatus.merge(detail)
        val queueLine = PullRequestStatus.mergeQueue(queue)
        val checks = PullRequestStatus.checks(detail.checks)
        val buttons = actionButtons(detail, queue)
        if (merge == null && queueLine == null && checks == null && buttons == null) return null
        val box = JPanel(VerticalLayout(JBUI.scale(4))).apply {
            isOpaque = false
            border = JBUI.Borders.compound(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(8, 10))
        }
        merge?.let { box.add(statusLabel(it)) }
        queueLine?.let { box.add(statusLabel(it)) }
        checks?.let { box.add(statusLabel(it)) }
        PullRequestStatus.sortedChecks(detail.checks).forEach { box.add(checkRow(it)) }
        buttons?.let(box::add)
        return box
    }

    /** Merge, Ready for Review, Update Branch, Delete Branch, Close / Reopen and Convert to Draft, as allowed. */
    private fun actionButtons(detail: PullRequestDetail, queue: MergeQueueInfo?): JComponent? {
        val can = PullRequestAvailability.of(detail, repo)
        val queueAction = PullRequestAvailability.queueAction(detail, repo, queue)
        val pr = detail.pullRequest
        val row = JPanel(FlowLayout(FlowLayout.LEFT, 0, 0)).apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(4)
        }
        fun button(key: String, primary: Boolean = false, onClick: (JComponent) -> Unit) {
            if (row.componentCount > 0) row.add(Box.createHorizontalStrut(JBUI.scale(8)))
            row.add(JButton(MyMessageBundle.message(key)).apply {
                if (primary) putClientProperty(DarculaButtonUI.DEFAULT_STYLE_KEY, true)
                addActionListener { onClick(this) }
            })
        }
        when (queueAction) {
            QueueAction.ENQUEUE -> button("pr.action.enqueue", primary = true) { change { viewModel.enqueue() } }
            QueueAction.DEQUEUE -> button("pr.action.dequeue") { change { viewModel.dequeue() } }
            null -> if (can.merge && queue?.enabled != true) button("pr.action.merge", primary = true) { PullRequestOperations.merge(project, repo, detail) }
        }
        if (can.markReady) button("pr.action.ready", primary = true) {
            PullRequestOperations.launch(project, pr.number) { setDraft(repo, pr, false) }
        }
        if (can.updateBranch) button("pr.action.update.branch") { owner ->
            val choices = listOf(false, true)
            ChooserPopups.singleSelect(owner, MyMessageBundle.message("pr.action.update.branch"), choices, text = { rebase ->
                MyMessageBundle.message(if (rebase) "pr.update.branch.rebase" else "pr.update.branch.merge")
            }) { rebase -> PullRequestOperations.updateBranch(project, repo, detail, rebase) }
        }
        if (can.deleteBranch) button("pr.action.delete.branch") { PullRequestOperations.deleteBranch(project, repo, detail) }
        if (can.convertToDraft) button("pr.action.draft") {
            PullRequestOperations.launch(project, pr.number) { setDraft(repo, pr, true) }
        }
        if (can.close) button("pr.action.close") { PullRequestOperations.launch(project, pr.number) { setOpen(repo, pr, false) } }
        if (can.reopen) button("pr.action.reopen") { PullRequestOperations.launch(project, pr.number) { setOpen(repo, pr, true) } }
        return row.takeIf { it.componentCount > 0 }
    }

    private fun statusLabel(line: PullRequestStatus.Line) = JBLabel(line.text, levelIcon(line.level), JBLabel.LEADING).apply {
        font = JBFont.regular().asBold()
    }

    private fun levelIcon(level: PullRequestStatus.Level): Icon = when (level) {
        PullRequestStatus.Level.OK -> AllIcons.RunConfigurations.TestState.Green2
        PullRequestStatus.Level.WARNING -> AllIcons.RunConfigurations.TestState.Yellow2
        PullRequestStatus.Level.ERROR -> AllIcons.RunConfigurations.TestState.Red2
        PullRequestStatus.Level.INFO -> AllIcons.General.Information
    }

    private fun checkRow(check: Check): JComponent = BorderLayoutPanel().apply {
        isOpaque = false
        border = JBUI.Borders.emptyLeft(20)
        val icon = when (check.state) {
            CheckState.SUCCESS -> AllIcons.RunConfigurations.TestState.Green2
            CheckState.FAILURE -> AllIcons.RunConfigurations.TestState.Red2
            CheckState.PENDING -> AllIcons.RunConfigurations.TestState.Yellow2
            CheckState.NEUTRAL -> AllIcons.RunConfigurations.TestIgnored
        }
        addToCenter(JBLabel(plainForSwing(check.name), icon, JBLabel.LEADING).apply {
            check.description?.let { toolTipText = plainForSwing(it) }
        })
        check.description?.let {
            addToRight(BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(JBLabel(plainForSwing(it)).apply {
                    foreground = NamedColorUtil.getInactiveTextColor()
                    font = JBFont.small()
                    border = JBUI.Borders.emptyRight(8)
                })
                check.url?.let { url -> addToRight(ActionLink(MyMessageBundle.message("pr.detail.checks.details")) { BrowserUtil.browse(url) }) }
            })
        } ?: check.url?.let { url -> addToRight(ActionLink(MyMessageBundle.message("pr.detail.checks.details")) { BrowserUtil.browse(url) }) }
    }

    private fun renderSidebar(detail: PullRequestDetail) {
        val pr = detail.pullRequest
        sidebar.removeAll()
        val canEdit = PullRequestAvailability.of(detail, repo).editMetadata
        fun section(title: String, edit: ((JComponent) -> Unit)? = null) = sidebar.add(BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(if (sidebar.componentCount == 0) 0 else 10)
            addToCenter(JBLabel(title).apply {
                font = JBFont.small().asBold()
                foreground = NamedColorUtil.getInactiveTextColor()
            })
            if (canEdit && edit != null) {
                lateinit var link: ActionLink
                link = ActionLink(MyMessageBundle.message("issue.detail.sidebar.edit")) { edit(link) }
                addToRight(link)
            }
        })
        fun none() = sidebar.add(JBLabel(MyMessageBundle.message("issue.detail.sidebar.none")).apply { foreground = NamedColorUtil.getInactiveTextColor() })
        fun person(login: String, avatarUrl: String?, stateIcon: Icon? = null, tooltip: String? = null, rerequest: (() -> Unit)? = null) {
            val label = JBLabel(plainForSwing(login))
            avatarUrl?.let { label.icon = service<AvatarCache>().icon(it, 20) { label.repaint() } }
            val row = BorderLayoutPanel().apply {
                isOpaque = false
                addToCenter(label)
                addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0)).apply {
                    isOpaque = false
                    rerequest?.let { add(InplaceButton(MyMessageBundle.message("pr.detail.reviewer.rerequest"), AllIcons.Actions.Refresh) { it() }) }
                    stateIcon?.let { add(JBLabel(it).apply { toolTipText = tooltip }) }
                })
            }
            sidebar.add(row)
        }

        section(MyMessageBundle.message("pr.detail.sidebar.reviewers")) { editReviewers(it, detail) }
        if (detail.reviewers.isEmpty()) none()
        detail.reviewers.forEach { reviewer ->
            val (icon, text) = when (reviewer.state) {
                ReviewerState.REQUESTED -> AllIcons.RunConfigurations.TestState.Yellow2 to MyMessageBundle.message("pr.detail.reviewer.requested")
                ReviewerState.APPROVED -> AllIcons.RunConfigurations.TestState.Green2 to MyMessageBundle.message("pr.review.approved")
                ReviewerState.CHANGES_REQUESTED -> AllIcons.RunConfigurations.TestState.Red2 to MyMessageBundle.message("pr.review.changes.requested")
                ReviewerState.COMMENTED -> AllIcons.General.Balloon to views.reviewVerb(io.github.natank25.api.model.ReviewState.COMMENTED)
            }
            val rerequest = if (reviewer.state != ReviewerState.REQUESTED && reviewer.id != null && canRerequest(detail)) {
                { change { viewModel.rerequestReview(reviewer) } }
            } else null
            person(reviewer.name, reviewer.avatarUrl, icon, text, rerequest)
        }
        section(MyMessageBundle.message("filter.assignee")) { editAssignees(it, pr) }
        if (pr.assignees.isEmpty()) none()
        pr.assignees.forEach { person(it.login, it.avatarUrl) }
        section(MyMessageBundle.message("issue.detail.sidebar.labels")) { editLabels(it, pr) }
        if (pr.labels.isEmpty()) none()
        pr.labels.forEach { sidebar.add(LabelChips(maxChips = 1).apply { labels = listOf(it) }) }
        section(MyMessageBundle.message("issue.filter.milestone")) { editMilestone(it, pr) }
        pr.milestone?.let { sidebar.add(JBLabel(plainForSwing(it.title))) } ?: none()
        if (detail.closingIssues.isNotEmpty()) {
            section(MyMessageBundle.message("pr.detail.sidebar.closes"))
            detail.closingIssues.forEach { issue ->
                val sameRepo = issue.repository.equals(repo.fullName, ignoreCase = true)
                val text = (if (sameRepo) "#${issue.number}" else "${issue.repository}#${issue.number}") + " " + issue.title
                sidebar.add(ActionLink(plainForSwing(text)) {
                    if (sameRepo) IssueEditorOpener.open(project, repo, issue.number) else BrowserUtil.browse(issue.url)
                }.apply {
                    icon = if (issue.isOpen) GHInPlaceIcons.IssueOpen else GHInPlaceIcons.IssueClosed
                    toolTipText = plainForSwing(issue.title)
                })
            }
        }
        sidebar.revalidate()
        sidebar.repaint()
    }

    /** Loads repository metadata in the background, then shows a picker on the EDT. */
    private fun <T> withMetadata(load: suspend () -> T, show: (T) -> Unit) {
        scope.launch {
            try {
                val data = load()
                withContext(Dispatchers.EDT) { show(data) }
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("pr.change.failed", file.number), e.error) }
            }
        }
    }

    private val issues get() = project.service<IssuesRepository>()

    /** Users who can be assigned and the organization's teams, without the author, who cannot review their own. */
    private fun editReviewers(owner: JComponent, detail: PullRequestDetail) = withMetadata({
        coroutineScope {
            val users = async { issues.assignableUsers(repo) }
            val teams = async { repository.teams(repo) }
            users.await() to teams.await()
        }
    }) { (users, teams) ->
        val pr = detail.pullRequest
        val choices = users.filter { it.id != null && it.login != pr.author?.login }.map { ReviewerChoice(it.id!!, it.login, false) } +
            teams.map { ReviewerChoice(it.id, it.slug, true) }
        val requested = detail.reviewers.filter { it.state == ReviewerState.REQUESTED }.mapNotNull { it.id }.toSet()
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("pr.detail.sidebar.reviewers"), choices,
            choices.filter { it.id in requested }.toSet(), { if (it.isTeam) "${repo.owner}/${it.name}" else it.name }) { chosen ->
            if (chosen.map { it.id }.toSet() == requested) return@multiSelect
            PullRequestOperations.launch(project, pr.number) {
                requestReviews(repo, pr, chosen.filterNot { it.isTeam }.map { it.id }, chosen.filter { it.isTeam }.map { it.id })
            }
        }
    }

    private data class ReviewerChoice(val id: String, val name: String, val isTeam: Boolean)

    private fun editLabels(owner: JComponent, pr: PullRequest) = withMetadata({ issues.labels(repo) }) { labels ->
        val byId = labels.associateBy { it.id }
        val current = pr.labels.map { it.id }.toSet()
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("issue.detail.sidebar.labels"), labels.map { it.id }, current,
            { byId.getValue(it).name }) { chosen ->
            if (chosen != current) update(pr, IssueChanges(labelIds = labels.filter { it.id in chosen }.map { it.id }))
        }
    }

    private fun editAssignees(owner: JComponent, pr: PullRequest) = withMetadata({ issues.assignableUsers(repo) }) { users ->
        val withIds = users.filter { it.id != null }
        val current = withIds.filter { user -> pr.assignees.any { it.login == user.login } }.map { it.id!! }.toSet()
        val byId = withIds.associateBy { it.id!! }
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("filter.assignee"), withIds.map { it.id!! }, current,
            { byId.getValue(it).login }) { chosen ->
            if (chosen != current) update(pr, IssueChanges(assigneeIds = withIds.filter { it.id in chosen }.map { it.id!! }))
        }
    }

    private fun editMilestone(owner: JComponent, pr: PullRequest) = withMetadata({ issues.openMilestones(repo) }) { milestones ->
        val choices: List<Milestone?> = listOf(null) + milestones
        ChooserPopups.singleSelect(owner, MyMessageBundle.message("issue.filter.milestone"), choices.map { Optional.ofNullable(it) },
            { it.orElse(null)?.title ?: MyMessageBundle.message("issue.filter.no.milestone") }) { chosen ->
            val milestone = chosen.orElse(null)
            if (milestone?.id == pr.milestone?.id) return@singleSelect
            update(pr, IssueChanges(milestone = milestone?.let { MilestoneChange.Set(it.id) } ?: MilestoneChange.Clear))
        }
    }

    private fun update(pr: PullRequest, changes: IssueChanges) =
        PullRequestOperations.launch(project, pr.number) { update(repo, pr, changes) }

    private fun postComment(body: String) = submit { viewModel.addComment(body) }

    private fun review(event: ReviewEvent, body: String) = submit { viewModel.submitReview(event, body) }

    private fun submit(action: suspend () -> GitHubApiError?) {
        val box = activeComposer
        box.setBusy(true)
        box.showError(null)
        scope.launch {
            val error = action()
            withContext(Dispatchers.EDT) {
                box.setBusy(false)
                if (error == null) box.clear() else box.showError(error.toUserMessage())
            }
        }
    }

    /** Same-repository issues and pull requests open in their tab; other repositories open on GitHub. */
    private fun referenceLink(reference: TimelineItem.Reference): String =
        if (reference.repository.equals(repo.fullName, ignoreCase = true)) MarkdownRenderer.ISSUE_LINK_PREFIX + reference.number
        else reference.url

    private fun newPane() = MarkdownPane(userUrlPrefix, onIssueLink = { number -> NumberLinks.open(project, scope, repo, number) })

    internal companion object {
        /** Whether the comment box of pull request tabs is hidden to its bar, for every tab. */
        const val COMMENT_BOX_COLLAPSED = "GHInPlace.PullRequest.CommentBoxCollapsed"
    }
}
