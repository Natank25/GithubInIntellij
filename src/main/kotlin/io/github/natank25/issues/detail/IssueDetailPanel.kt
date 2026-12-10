package io.github.natank25.issues.detail

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.ex.FileEditorManagerEx
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.JBColor
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueDetail
import io.github.natank25.api.model.IssueState
import io.github.natank25.api.model.IssueStateReason
import io.github.natank25.api.model.TimelineItem
import io.github.natank25.issues.IssuesChangedListener
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.ui.AvatarCache
import io.github.natank25.ui.GHInPlaceIcons
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.MarkdownPane
import io.github.natank25.ui.MarkdownRenderer
import io.github.natank25.ui.ScrollablePanel
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FlowLayout
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.ScrollPaneConstants

/**
 * One issue in an editor tab: header, description, timeline with editable comments, a read-only sidebar
 * (assignees, labels, milestone) and the comment box.
 */
class IssueDetailPanel(
    private val project: Project,
    private val scope: CoroutineScope,
    private val file: IssueVirtualFile,
) : BorderLayoutPanel() {
    private val repo = file.repo
    private val repository = project.service<IssuesRepository>()
    private val userUrlPrefix = repo.server.webUrl.trimEnd('/') + "/"

    internal val viewModel = IssueDetailViewModel(scope, object : IssueDetailSource {
        override suspend fun load() = repository.issueDetail(repo, file.number)
        override suspend fun addComment(issue: Issue, body: String) {
            repository.addComment(repo, issue, body)
        }
        override suspend fun updateComment(commentId: String, body: String) {
            repository.updateComment(repo, file.number, commentId, body)
        }
        override suspend fun deleteComment(commentId: String) = repository.deleteComment(repo, file.number, commentId)
    })

    private val views = TimelineViews(::newPane)
    private val content = ScrollablePanel(VerticalLayout(JBUI.scale(12))).apply { border = JBUI.Borders.empty(12, 16) }
    private val sidebar = ScrollablePanel(VerticalLayout(JBUI.scale(4))).apply { border = JBUI.Borders.empty(12) }
    private val placeholder = JBPanelWithEmptyText()
    private val composer = CommentComposer(newPane(), ::postComment)
    private var rendered: IssueDetail? = null

    val preferredFocus: JComponent get() = composer.textArea

    init {
        addToCenter(placeholder)
        addToRight(JBScrollPane(sidebar, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER).apply {
            border = JBUI.Borders.customLineLeft(JBColor.border())
            preferredSize = JBUI.size(220, 0)
        })
        addToBottom(composer)
        composer.isEnabled = false

        scope.launch(Dispatchers.EDT) { viewModel.state.collect(::render) }
        project.messageBus.connect(scope).subscribe(IssuesChangedListener.TOPIC, IssuesChangedListener { changedRepo, number ->
            if (changedRepo == repo && (number == null || number == file.number)) viewModel.refresh()
        })
    }

    private fun render(state: IssueDetailState) {
        val detail = state.detail
        if (detail == null) {
            showPlaceholder(state)
            return
        }
        if (detail != rendered) {
            rendered = detail
            file.issue = detail.issue
            FileEditorManagerEx.getInstanceEx(project).updateFilePresentation(file)
            renderContent(detail)
            renderSidebar(detail.issue)
            composer.isEnabled = true
            if (components.none { it is JBScrollPane && it.viewport.view === content }) {
                remove(placeholder)
                addToCenter(JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
                    .apply { border = JBUI.Borders.empty() })
                revalidate()
            }
        }
        showRefreshError(state)
    }

    private fun showPlaceholder(state: IssueDetailState) {
        val text = placeholder.emptyText.clear()
        val error = state.error
        if (state.loading || error == null) {
            text.appendText(MyMessageBundle.message("issue.detail.loading"))
        } else {
            text.appendText(error.toUserMessage(), SimpleTextAttributes.ERROR_ATTRIBUTES)
            text.appendLine(MyMessageBundle.message("issue.list.retry"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { viewModel.refresh() }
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
                addToRight(ActionLink(MyMessageBundle.message("issue.list.retry")) { viewModel.refresh() })
            }.also { content.add(it, 0) }
        }
        content.revalidate()
        content.repaint()
    }

    private fun renderContent(detail: IssueDetail) {
        val issue = detail.issue
        content.removeAll()
        errorBanner = null
        content.add(header(issue))
        content.add(views.commentCard(issue.author, issue.createdAt, detail.bodyLastEditedAt, detail.body,
            MyMessageBundle.message("issue.detail.verb.opened"),
            TimelineViews.CommentActions(onSave = null, onDelete = null, url = issue.url)))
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

    private fun header(issue: Issue): JComponent {
        val title = JTextArea(issue.title).apply {
            isEditable = false
            isOpaque = false
            lineWrap = true
            wrapStyleWord = true
            font = JBFont.h2().asBold()
            border = JBUI.Borders.empty()
        }
        val stateText = when {
            issue.state == IssueState.OPEN -> MyMessageBundle.message("issue.filter.state.open")
            issue.stateReason == IssueStateReason.NOT_PLANNED -> MyMessageBundle.message("issue.detail.state.not.planned")
            else -> MyMessageBundle.message("issue.filter.state.closed")
        }
        val subtitle = JBLabel(
            MyMessageBundle.message("issue.detail.subtitle", stateText, issue.number,
                issue.author?.login ?: MyMessageBundle.message("issue.author.ghost"),
                DateFormatUtil.formatPrettyDate(issue.createdAt.toEpochMilli()), issue.commentCount),
            GHInPlaceIcons.forIssue(issue), JBLabel.LEADING,
        ).apply { foreground = NamedColorUtil.getInactiveTextColor() }
        return BorderLayoutPanel().apply {
            isOpaque = false
            addToCenter(title)
            addToBottom(BorderLayoutPanel().apply {
                isOpaque = false
                border = JBUI.Borders.emptyTop(4)
                addToCenter(subtitle)
                addToRight(JPanel(FlowLayout(FlowLayout.RIGHT, JBUI.scale(10), 0)).apply {
                    isOpaque = false
                    add(ActionLink(MyMessageBundle.message("issue.list.action.refresh")) { viewModel.refresh() })
                    add(ActionLink(MyMessageBundle.message("action.GHInPlace.Issue.OpenInBrowser.text")) { BrowserUtil.browse(issue.url) })
                })
            })
        }
    }

    private fun renderSidebar(issue: Issue) {
        sidebar.removeAll()
        fun section(title: String) = sidebar.add(JBLabel(title).apply {
            font = JBFont.small().asBold()
            foreground = NamedColorUtil.getInactiveTextColor()
            border = JBUI.Borders.emptyTop(if (sidebar.componentCount == 0) 0 else 10)
        })
        fun none() = sidebar.add(JBLabel(MyMessageBundle.message("issue.detail.sidebar.none")).apply { foreground = NamedColorUtil.getInactiveTextColor() })

        section(MyMessageBundle.message("issue.filter.assignee"))
        if (issue.assignees.isEmpty()) none()
        issue.assignees.forEach { actor ->
            val label = JBLabel(actor.login)
            label.icon = service<AvatarCache>().icon(actor.avatarUrl, 20) { label.repaint() }
            sidebar.add(label)
        }
        section(MyMessageBundle.message("issue.detail.sidebar.labels"))
        if (issue.labels.isEmpty()) none()
        issue.labels.forEach { sidebar.add(LabelChips(maxChips = 1).apply { labels = listOf(it) }) }
        section(MyMessageBundle.message("issue.filter.milestone"))
        issue.milestone?.let { sidebar.add(JBLabel(it.title)) } ?: none()
        sidebar.revalidate()
        sidebar.repaint()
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

    /** Same-repository issues open in the IDE; pull requests and other repositories open on GitHub. */
    private fun referenceLink(reference: TimelineItem.Reference): String =
        if (!reference.isPullRequest && reference.repository.equals(repo.fullName, ignoreCase = true)) {
            MarkdownRenderer.ISSUE_LINK_PREFIX + reference.number
        } else reference.url

    private fun newPane() = MarkdownPane(userUrlPrefix, onIssueLink = { number -> IssueEditorOpener.open(project, repo, number) })
}
