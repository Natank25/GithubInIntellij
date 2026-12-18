package io.github.natank25.issues.detail

import com.intellij.icons.AllIcons
import com.intellij.ui.InplaceButton
import com.intellij.ui.OnePixelSplitter
import com.intellij.ide.util.PropertiesComponent
import io.github.natank25.auth.GitHubAuthService
import com.intellij.notification.NotificationType
import com.intellij.notification.NotificationGroupManager
import io.github.natank25.api.RepoCoordinates
import com.intellij.ide.BrowserUtil
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionPlaces
import com.intellij.openapi.actionSystem.DataSink
import com.intellij.openapi.actionSystem.UiDataProvider
import com.intellij.ui.components.JBTextField
import com.intellij.openapi.application.EDT
import com.intellij.openapi.Disposable
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiError
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.CloseReason
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueChanges
import io.github.natank25.api.model.Milestone
import io.github.natank25.api.model.MilestoneChange
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.IssueRelations
import io.github.natank25.api.model.RelatedIssue
import io.github.natank25.search.SearchQualifiers
import io.github.natank25.ui.SearchPopup
import io.github.natank25.ui.plainForSwing
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.issues.edit.IssueFormModel
import io.github.natank25.issues.list.IssueDataKeys
import io.github.natank25.pullrequests.detail.NumberLinks
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.notifyFailure
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.MarkdownRenderer
import io.github.natank25.ui.ScrollablePanel
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import java.util.Optional
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.ScrollPaneConstants


/** Whether the issue tab shows its details pane, and the pane's share of the width; for every issue tab. */
private const val DETAILS_SHOWN_KEY = "GHInPlace.issue.detailsShown"
private const val DETAILS_PROPORTION_KEY = "GHInPlace.issue.detailsProportion"

/**
 * One issue: header, description (its task checkboxes can be ticked), timeline with editable comments, the
 * assignees, labels and milestone, and the comment box. In an editor tab they sit in a sidebar; [compact] (a narrow
 * tool window) puts them under the header. [onIssue] gets the issue each time it loads.
 */
class IssueDetailPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val repo: RepoCoordinates,
    private val number: Int,
    /** Owns the embedded Markdown editors, such as the issue's [com.intellij.openapi.fileEditor.FileEditor]. */
    private val disposable: Disposable,
    private val compact: Boolean = false,
    private val onIssue: (Issue) -> Unit = {},
) : BorderLayoutPanel(), UiDataProvider {
    private val repository = project.service<IssuesRepository>()
    private val userUrlPrefix = repo.server.webUrl.trimEnd('/') + "/"

    internal val viewModel = IssueDetailViewModel(scope, object : IssueDetailSource {
        override suspend fun load() = repository.issueDetail(repo, number)
        override suspend fun addComment(issue: Issue, body: String) {
            repository.addComment(repo, issue, body)
        }
        override suspend fun updateComment(commentId: String, body: String) {
            repository.updateComment(repo, number, commentId, body)
        }
        override suspend fun deleteComment(commentId: String) = repository.deleteComment(repo, number, commentId)
        override suspend fun updateIssue(issue: Issue, changes: IssueChanges) {
            repository.updateIssue(repo, issue, changes)
        }
        override suspend fun closeIssue(issue: Issue, reason: CloseReason) {
            repository.closeIssue(repo, issue, reason)
        }
        override suspend fun reopenIssue(issue: Issue) {
            repository.reopenIssue(repo, issue)
        }
        override suspend fun relations() = repository.relations(repo, number)
        override suspend fun changeRelation(change: RelationChange, relations: IssueRelations) = when (change) {
            is RelationChange.AddSubIssue -> repository.addSubIssue(repo, number, relations.issueId, change.other)
            is RelationChange.RemoveSubIssue -> repository.removeSubIssue(repo, number, relations.issueId, change.other)
            is RelationChange.AddBlockedBy -> repository.addBlockedBy(repo, number, relations.issueId, change.other)
            is RelationChange.RemoveBlockedBy -> repository.removeBlockedBy(repo, number, relations.issueId, change.other)
        }
    })

    private val views = TimelineViews(::newPane) { text -> MarkdownEditor(project, disposable, text) }
    private val content = ScrollablePanel(VerticalLayout(JBUI.scale(12))).apply { border = JBUI.Borders.empty(12, 16) }
    private val sidebar = ScrollablePanel(VerticalLayout(JBUI.scale(4))).apply { border = JBUI.Borders.empty(12) }
    private val placeholder = JBPanelWithEmptyText()

    /** Where the issue (or the placeholder) goes, left of the details pane in the tab's layout. */
    private val main = BorderLayoutPanel()
    private val contentScroll = JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
        .apply { border = JBUI.Borders.empty() }

    /** The tab's layout: the issue and the details pane (assignees, labels, milestone), with a draggable divider. */
    private val splitter = OnePixelSplitter(false, DETAILS_PROPORTION_KEY, 0.78f).apply {
        setHonorComponentsMinimumSize(true)
        firstComponent = main
    }
    private val detailsPane = BorderLayoutPanel().apply {
        minimumSize = JBUI.size(160, 0)
        addToTop(BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(8, 12, 0, 6)
            addToCenter(JBLabel(MyMessageBundle.message("issue.detail.details")).apply {
                font = JBFont.small().asBold()
                foreground = NamedColorUtil.getInactiveTextColor()
            })
            addToRight(InplaceButton(MyMessageBundle.message("issue.detail.details.hide"), AllIcons.General.ChevronRight) { showDetails(false) })
        })
        addToCenter(JBScrollPane(sidebar, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            .apply { border = JBUI.Borders.empty() })
    }

    /** What is left of the details pane when collapsed: a strip with a button to bring it back. */
    private val detailsStrip = BorderLayoutPanel().apply {
        border = JBUI.Borders.compound(JBUI.Borders.customLineLeft(JBColor.border()), JBUI.Borders.empty(8, 4))
        addToTop(InplaceButton(MyMessageBundle.message("issue.detail.details.show"), AllIcons.General.ChevronLeft) { showDetails(true) })
    }
    private val composer = CommentComposer(project, disposable, onSubmit = ::postComment)
    private var rendered: IssueDetail? = null
    private var renderedRelations: IssueRelations? = null

    val preferredFocus: JComponent get() = composer.preferredFocus

    override fun uiDataSnapshot(sink: DataSink) {
        sink[IssueDataKeys.REPO] = repo
        sink[IssueDataKeys.ISSUE] = viewModel.state.value.detail?.issue
    }

    init {
        main.addToCenter(placeholder)
        if (compact) {
            sidebar.border = JBUI.Borders.empty()
            addToCenter(main)
        } else {
            sidebar.border = JBUI.Borders.empty(8, 12, 12, 12)
            addToCenter(splitter)
            showDetails(PropertiesComponent.getInstance().getBoolean(DETAILS_SHOWN_KEY, true))
        }
        addToBottom(composer)
        composer.isEnabled = false

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { changedRepo, number ->
            if (changedRepo == repo && (number == null || number == this.number)) viewModel.refresh()
        })
    }

    private fun render(state: IssueDetailState) {
        val detail = state.detail
        if (detail == null) {
            showPlaceholder(state)
            return
        }
        if (detail != rendered || state.relations != renderedRelations) {
            val contentChanged = detail != rendered
            rendered = detail
            renderedRelations = state.relations
            if (contentChanged) {
                onIssue(detail.issue)
                renderContent(detail)
            }
            renderSidebar(detail.issue, detail.viewerCanUpdate, state.relations)
            composer.isEnabled = true
            if (contentScroll.parent !== main) {
                main.removeAll()
                main.addToCenter(contentScroll)
                main.revalidate()
            }
        }
        showRefreshError(state)
    }

    /** Shows or collapses the details pane (the tab's layout), and remembers it for every issue tab. */
    private fun showDetails(show: Boolean) {
        PropertiesComponent.getInstance().setValue(DETAILS_SHOWN_KEY, show, true)
        splitter.secondComponent = if (show) detailsPane else null
        if (show) remove(detailsStrip) else addToRight(detailsStrip)
        revalidate()
        repaint()
    }

    private fun showPlaceholder(state: IssueDetailState) {
        val text = placeholder.emptyText.clear()
        val error = state.error
        if (state.loading || error == null) {
            text.appendText(MyMessageBundle.message("issue.detail.loading"))
        } else {
            text.appendText(error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES)
            text.appendLine(MyMessageBundle.message("list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { viewModel.refresh() }
        }
        placeholder.repaint()
    }

    /** A failed reload keeps the loaded issue on screen and shows the error above it. */
    private var errorBanner: JComponent? = null

    private fun showRefreshError(state: IssueDetailState) {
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

    private fun renderContent(detail: IssueDetail) {
        val issue = detail.issue
        content.removeAll()
        errorBanner = null
        content.add(header(issue, detail.viewerCanUpdate))
        if (compact) content.add(sidebar)
        content.add(views.commentCard(issue.author, issue.createdAt, detail.bodyLastEditedAt, detail.body,
            MyMessageBundle.message("issue.detail.verb.opened"),
            TimelineViews.CommentActions(onSave = if (detail.viewerCanUpdate) ::saveBody else null, onDelete = null, url = issue.url),
            onTask = if (detail.viewerCanUpdate) { index -> toggleTask(detail.body, index) } else null))
        for (item in detail.timeline) {
            val view = when (item) {
                is TimelineItem.Comment -> commentView(item)
                else -> views.eventRow(item, ::referenceLink)
            }
            view?.let(content::add)
        }
        content.revalidate()
        content.repaint()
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
                        withContext(Dispatchers.EDT) { composer.showError(error.toUserMessage()) }
                    }
                }
            }
        } else null
        return views.commentCard(comment.author, comment.createdAt, comment.lastEditedAt, comment.body,
            MyMessageBundle.message("issue.detail.verb.commented"), TimelineViews.CommentActions(onSave, onDelete, comment.url))
    }

    private fun header(issue: Issue, canEdit: Boolean): JComponent {
        val titleArea = JTextArea(issue.title).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = JBFont.h2().asBold()
            border = JBUI.Borders.empty()
        }
        val stateText = when {
            issue.state == IssueState.OPEN -> MyMessageBundle.message("filter.state.open")
            issue.stateReason == IssueStateReason.NOT_PLANNED -> MyMessageBundle.message("issue.detail.state.not.planned")
            else -> MyMessageBundle.message("filter.state.closed")
        }
        val subtitle = JBLabel(
            MyMessageBundle.message("issue.detail.subtitle", stateText, issue.number,
                issue.author?.login ?: MyMessageBundle.message("issue.author.ghost"),
                DateFormats.texts.date(issue.createdAt), issue.commentCount),
            GHInPlaceIcons.forIssue(issue), JBLabel.LEADING,
        ).apply { foreground = NamedColorUtil.getInactiveTextColor() }
        val header = BorderLayoutPanel().apply { isOpaque = false }
        fun showTitle() {
            header.removeAll()
            header.addToCenter(titleArea)
            header.addToBottom(BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(4)
                addToCenter(subtitle)
                addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(10), 0)).apply {
                    isOpaque = false
                    if (canEdit) {
                        add(ActionLink(MyMessageBundle.message("issue.detail.title.edit")) { editTitle(header, issue, ::showTitle) })
                        if (issue.state == IssueState.OPEN) {
                            add(ActionLink(MyMessageBundle.message("issue.detail.close")) { changeState { viewModel.close(CloseReason.COMPLETED) } })
                            add(ActionLink(MyMessageBundle.message("issue.detail.close.not.planned")) { changeState { viewModel.close(CloseReason.NOT_PLANNED) } })
                        } else {
                            add(ActionLink(MyMessageBundle.message("issue.detail.reopen")) { changeState { viewModel.reopen() } })
                        }
                    }
                    lateinit var branchLink: ActionLink
                    branchLink = ActionLink(MyMessageBundle.message("action.GHInPlace.Issue.CreateBranch.text")) {
                        val action = ActionManager.getInstance().getAction(CREATE_BRANCH_ACTION) ?: return@ActionLink
                        ActionManager.getInstance().tryToExecute(action, null, branchLink, ActionPlaces.UNKNOWN, true)
                    }
                    add(branchLink)
                    add(ActionLink(MyMessageBundle.message("list.action.refresh")) { viewModel.refresh() })
                    add(ActionLink(MyMessageBundle.message("action.GHInPlace.Issue.OpenInBrowser.text")) { BrowserUtil.browse(issue.url) })
                })
            })
            header.revalidate()
            header.repaint()
        }
        showTitle()
        return header
    }

    private fun editTitle(header: BorderLayoutPanel, issue: Issue, cancel: () -> Unit) {
        val field = JBTextField(issue.title).apply { font = JBFont.h2() }
        val error = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground() }
        val save = JButton(MyMessageBundle.message("issue.detail.title.save"))
        fun submit() {
            val newTitle = field.text.trim()
            if (newTitle.isEmpty() || newTitle.length > IssueFormModel.MAX_TITLE_LENGTH) {
                error.text = MyMessageBundle.message(if (newTitle.isEmpty()) "issue.create.error.title.blank" else "issue.create.error.title.long", IssueFormModel.MAX_TITLE_LENGTH)
                return
            }
            if (newTitle == issue.title) return cancel()
            save.isEnabled = false
            scope.launch {
                val failure = viewModel.edit(IssueChanges(title = newTitle)) { it.copy(issue = it.issue.copy(title = newTitle)) }
                withContext(Dispatchers.EDT) {
                    save.isEnabled = true
                    failure?.let { error.text = it.toUserMessage() }
                }
            }
        }
        save.addActionListener { submit() }
        field.addActionListener { submit() }
        header.removeAll()
        header.addToCenter(field)
        header.addToBottom(BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(4)
            addToCenter(error)
            addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0)).apply {
                isOpaque = false
                add(JButton(MyMessageBundle.message("issue.detail.comment.cancel")).apply { addActionListener { cancel() } })
                add(save)
            })
        })
        header.revalidate()
        header.repaint()
        field.requestFocusInWindow()
        field.selectAll()
    }

    private fun saveBody(body: String, done: (String?) -> Unit) {
        scope.launch {
            val failure = viewModel.edit(IssueChanges(body = body)) { it.copy(body = body) }
            withContext(Dispatchers.EDT) { done(failure?.toUserMessage()) }
        }
    }

    /** Ticks or unticks the description's [index]-th task checkbox and saves the description. */
    private fun toggleTask(body: String, index: Int) {
        val changed = TaskLists.toggle(body, index) ?: return
        saveBody(changed) { error ->
            if (error != null) notifyText(MyMessageBundle.message("issue.change.failed", number), error)
        }
    }

    private fun notifyText(title: String, text: String) {
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(title, text, NotificationType.ERROR).notify(project)
    }

    private fun changeState(change: suspend () -> GitHubApiError?) {
        scope.launch {
            change()?.let { error ->
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("issue.change.failed", number), error) }
            }
        }
    }

    private fun renderSidebar(issue: Issue, canEdit: Boolean, relations: IssueRelations?) {
        sidebar.removeAll()
        fun section(title: String, linkText: String = MyMessageBundle.message("issue.detail.sidebar.edit"), edit: ((JComponent) -> Unit)? = null) {
            sidebar.add(BorderLayoutPanel().apply {
            isOpaque = false
            border = JBUI.Borders.emptyTop(if (sidebar.componentCount == 0) 0 else 10)
            addToCenter(JBLabel(title).apply {
                font = JBFont.small().asBold()
                foreground = NamedColorUtil.getInactiveTextColor()
            })
            if (canEdit && edit != null) {
                lateinit var link: ActionLink
                link = ActionLink(linkText) { edit(link) }
                addToRight(link)
            }
            })
        }
        fun none() {
            sidebar.add(JBLabel(MyMessageBundle.message("issue.detail.sidebar.none")).apply { foreground = NamedColorUtil.getInactiveTextColor() })
        }

        section(MyMessageBundle.message("filter.assignee")) { editAssignees(it, issue) }
        if (issue.assignees.isEmpty()) none()
        issue.assignees.forEach { actor ->
            val label = JBLabel(actor.login)
            label.icon = service<AvatarCache>().icon(actor.avatarUrl, 20) { label.repaint() }
            sidebar.add(label)
        }
        section(MyMessageBundle.message("issue.detail.sidebar.labels")) { editLabels(it, issue) }
        if (issue.labels.isEmpty()) none()
        issue.labels.forEach { sidebar.add(LabelChips(maxChips = 1).apply { labels = listOf(it) }) }
        section(MyMessageBundle.message("issue.filter.milestone")) { editMilestone(it, issue) }
        issue.milestone?.let { sidebar.add(JBLabel(it.title)) } ?: none()
        if (relations != null) renderRelations(relations, canEdit, { title, edit -> section(title, MyMessageBundle.message("issue.relations.add"), edit) }, ::none)
        sidebar.revalidate()
        sidebar.repaint()
    }

    /** Parent, sub-issues ("3 of 5 done"), "Blocked by" and "Blocking". */
    private fun renderRelations(
        relations: IssueRelations, canEdit: Boolean,
        section: (String, ((JComponent) -> Unit)?) -> Unit, none: () -> Unit,
    ) {
        val linked = (relations.subIssues + relations.blockedBy + listOfNotNull(relations.parent)).map { it.repo to it.number }.toSet() + (repo to number)
        relations.parent?.let {
            section(MyMessageBundle.message("issue.relations.parent"), null)
            sidebar.add(relatedRow(it, remove = null))
        }
        val progress = if (relations.subIssuesTotal > 0) {
            "  " + MyMessageBundle.message("issue.relations.progress", relations.subIssuesCompleted.toString(), relations.subIssuesTotal.toString())
        } else ""
        section(MyMessageBundle.message("issue.relations.sub.issues") + progress, addRelation(MyMessageBundle.message("issue.relations.add.sub.issue"), linked, RelationChange::AddSubIssue))
        if (relations.subIssues.isEmpty()) none()
        relations.subIssues.forEach { sidebar.add(relatedRow(it, if (canEdit) RelationChange.RemoveSubIssue(it) else null)) }
        moreRow(relations.subIssuesTotal - relations.subIssues.size)
        section(MyMessageBundle.message("issue.relations.blocked.by"), addRelation(MyMessageBundle.message("issue.relations.add.blocked.by"), linked, RelationChange::AddBlockedBy))
        if (relations.blockedBy.isEmpty()) none()
        relations.blockedBy.forEach { sidebar.add(relatedRow(it, if (canEdit) RelationChange.RemoveBlockedBy(it) else null)) }
        moreRow(relations.blockedByTotal - relations.blockedBy.size)
        if (relations.blocking.isNotEmpty()) {
            section(MyMessageBundle.message("issue.relations.blocking"), null)
            relations.blocking.forEach { sidebar.add(relatedRow(it, remove = null)) }
            moreRow(relations.blockingTotal - relations.blocking.size)
        }
        val hasRelations = relations.parent != null || relations.subIssues.isNotEmpty() || relations.blockedBy.isNotEmpty() || relations.blocking.isNotEmpty()
        if (hasRelations) {
            sidebar.add(BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(6)
                addToLeft(ActionLink(MyMessageBundle.message("issue.relations.show.graph")) {
                    io.github.natank25.issues.graph.IssueGraphOpener.open(project, repo, number)
                }.apply { icon = AllIcons.Toolwindows.ToolWindowHierarchy })
            })
        }
    }

    private fun moreRow(more: Int) {
        if (more > 0) sidebar.add(JBLabel(MyMessageBundle.message("issue.relations.more", more.toString())).apply { foreground = NamedColorUtil.getInactiveTextColor() })
    }

    /** A linked issue: state icon and a link to its tab, with a remove button when [remove] is given. */
    private fun relatedRow(related: RelatedIssue, remove: RelationChange?): JComponent = BorderLayoutPanel().apply {
        isOpaque = false
        val prefix = if (related.repo == repo) "#${related.number}" else "${related.repo.fullName}#${related.number}"
        addToCenter(ActionLink(plainForSwing("$prefix ${related.title}")) { IssueEditorOpener.open(project, related.repo, related.number) }.apply {
            icon = GHInPlaceIcons.forIssue(related.state, related.stateReason)
            toolTipText = plainForSwing(related.title)
        })
        if (remove != null) {
            addToRight(InplaceButton(MyMessageBundle.message("issue.relations.remove"), AllIcons.Actions.Close) { changeRelation(remove) })
        }
    }

    /** The section's "Add" link: a search of the repository's issues, without those already linked. */
    private fun addRelation(title: String, linked: Set<Pair<RepoCoordinates, Int>>, change: (RelatedIssue) -> RelationChange): (JComponent) -> Unit = { owner ->
        SearchPopup.show(
            owner, scope,
            title = title,
            placeholder = MyMessageBundle.message("current.issue.link.search"),
            nothingFound = MyMessageBundle.message("current.issue.link.none"),
            search = { text ->
                val issues = repository.searchIssues(repo, SearchQualifiers.picker(repo.fullName, text, pullRequests = false)).items
                val typed = SearchQualifiers.typedNumber(text)
                issues.filter { (repo to it.number) !in linked }.sortedBy { it.number != typed }
            },
            present = { issue: Issue -> SearchPopup.Presentation(issue.title, "#${issue.number}", GHInPlaceIcons.forIssue(issue)) },
        ) { issue -> changeRelation(change(RelatedIssue(issue.id, repo, issue.number, issue.title, issue.state, issue.stateReason, issue.url))) }
    }

    private fun changeRelation(change: RelationChange) {
        scope.launch {
            viewModel.changeRelation(change)?.let { error ->
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("issue.change.failed", number), error) }
            }
        }
    }

    /** Loads repository metadata in the background, then shows a picker on the EDT. */
    private fun <T> withMetadata(load: suspend () -> T, show: (T) -> Unit) {
        scope.launch {
            try {
                val data = load()
                withContext(Dispatchers.EDT) { show(data) }
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("issue.change.failed", number), e.error) }
            }
        }
    }

    private fun editLabels(owner: JComponent, issue: Issue) = withMetadata({ repository.labels(repo) }) { labels ->
        val byId = labels.associateBy { it.id }
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("issue.detail.sidebar.labels"), labels.map { it.id },
            issue.labels.map { it.id }.toSet(), { byId.getValue(it).name }) { chosen ->
            val newLabels = labels.filter { it.id in chosen }
            applyEdit(IssueChanges(labelIds = newLabels.map { it.id })) { it.copy(issue = it.issue.copy(labels = newLabels)) }
        }
    }

    private fun editAssignees(owner: JComponent, issue: Issue) = withMetadata({ repository.assignableUsers(repo) }) { users ->
        val withIds = users.filter { it.id != null }
        val current = issue.assignees.map { it.login }.toSet()
        val byId = withIds.associateBy { it.id!! }
        ChooserPopups.multiSelect(owner, MyMessageBundle.message("filter.assignee"), withIds.map { it.id!! },
            withIds.filter { it.login in current }.map { it.id!! }.toSet(), { byId.getValue(it).login }) { chosen ->
            val newAssignees = withIds.filter { it.id in chosen }
            applyEdit(IssueChanges(assigneeIds = newAssignees.map { it.id!! })) { it.copy(issue = it.issue.copy(assignees = newAssignees)) }
        }
    }

    private fun editMilestone(owner: JComponent, issue: Issue) = withMetadata({ repository.openMilestones(repo) }) { milestones ->
        val choices: List<Milestone?> = listOf(null) + milestones
        ChooserPopups.singleSelect(owner, MyMessageBundle.message("issue.filter.milestone"), choices.map { Optional.ofNullable(it) },
            { it.orElse(null)?.title ?: MyMessageBundle.message("issue.filter.no.milestone") }) { chosen ->
            val milestone = chosen.orElse(null)
            if (milestone?.id == issue.milestone?.id) return@singleSelect
            val change = milestone?.let { MilestoneChange.Set(it.id) } ?: MilestoneChange.Clear
            applyEdit(IssueChanges(milestone = change)) { it.copy(issue = it.issue.copy(milestone = milestone)) }
        }
    }

    private fun applyEdit(changes: IssueChanges, optimistic: (IssueDetail) -> IssueDetail) {
        scope.launch {
            viewModel.edit(changes, optimistic)?.let { error ->
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("issue.change.failed", number), error) }
            }
        }
    }

    private fun postComment(body: String) {
        composer.setBusy(true)
        composer.showError(null)
        scope.launch {
            val error = viewModel.addComment(body)
            withContext(Dispatchers.EDT) {
                composer.setBusy(false)
                if (error == null) composer.clear() else composer.showError(error.toUserMessage())
            }
        }
    }

    /** Same-repository issues and pull requests open in their tab; other repositories open on GitHub. */
    private fun referenceLink(reference: TimelineItem.Reference): String =
        if (reference.repository.equals(repo.fullName, ignoreCase = true)) {
            MarkdownRenderer.ISSUE_LINK_PREFIX + reference.number
        } else reference.url

    private fun newPane() = MarkdownPane(userUrlPrefix, onIssueLink = { number -> NumberLinks.open(project, scope, repo, number) })
}

private const val CREATE_BRANCH_ACTION = "GHInPlace.Issue.CreateBranch"
