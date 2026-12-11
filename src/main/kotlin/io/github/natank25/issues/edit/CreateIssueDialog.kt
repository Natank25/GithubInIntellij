package io.github.natank25.issues.edit

import com.intellij.openapi.components.service
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.DialogWrapper.IdeModalityType
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.Align
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.Issue
import io.github.natank25.api.model.IssueTemplate
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.MarkdownEditor
import io.github.natank25.ui.toUserMessage
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.event.DocumentEvent

/**
 * "New Issue" window. On OK it creates the issue, then calls [onCreated]; it stays open with the error if GitHub
 * refuses.
 *
 * Not modal: the Markdown preview attaches and updates through non-modal EDT coroutines, which a modal dialog
 * would hold back until it closes, leaving the preview blank.
 */
class CreateIssueDialog(
    private val project: Project,
    private val repo: RepoCoordinates,
    private val form: IssueFormModel,
    private val onCreated: (Issue) -> Unit = {},
) : DialogWrapper(project, true, IdeModalityType.MODELESS) {

    private val titleField = JBTextField()
    private val bodyEditor = MarkdownEditor(project, disposable, initialText = form.body, fileName = "issue.md")
    private val labelsLink = ActionLink("") { pickLabels() }
    private val assigneesLink = ActionLink("") { pickAssignees() }
    private val milestoneLink = ActionLink("") { pickMilestone() }

    init {
        title = MyMessageBundle.message("issue.create.title", repo.fullName)
        setOKButtonText(MyMessageBundle.message("issue.create.ok"))
        titleField.document.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                form.title = titleField.text
            }
        })
        bodyEditor.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: com.intellij.openapi.editor.event.DocumentEvent) {
                form.body = bodyEditor.text
            }
        })
        refreshPickers()
        init()
    }

    override fun createCenterPanel(): JComponent = panel {
        if (form.templates.isNotEmpty()) {
            row(MyMessageBundle.message("issue.create.template")) {
                cell(templateCombo()).align(AlignX.FILL)
            }
        }
        row(MyMessageBundle.message("issue.create.issue.title")) {
            cell(titleField).align(AlignX.FILL)
        }
        row {
            cell(bodyEditor.component).align(Align.FILL)
        }.resizableRow()
        row(MyMessageBundle.message("issue.detail.sidebar.labels") + ":") { cell(labelsLink) }
        row(MyMessageBundle.message("issue.filter.assignee") + ":") { cell(assigneesLink) }
        row(MyMessageBundle.message("issue.filter.milestone") + ":") { cell(milestoneLink) }
    }.apply { preferredSize = JBUI.size(820, 600) }

    override fun getPreferredFocusedComponent(): JComponent = titleField

    override fun doValidate(): ValidationInfo? = when (form.validate()) {
        TitleProblem.BLANK -> ValidationInfo(MyMessageBundle.message("issue.create.error.title.blank"), titleField)
        TitleProblem.TOO_LONG -> ValidationInfo(MyMessageBundle.message("issue.create.error.title.long", IssueFormModel.MAX_TITLE_LENGTH), titleField)
        null -> null
    }

    override fun doOKAction() {
        if (!okAction.isEnabled) return
        val draft = form.toDraft()
        try {
            val issue = runWithModalProgressBlocking(project, MyMessageBundle.message("issue.create.progress")) {
                project.service<IssuesRepository>().createIssue(repo, draft)
            }
            super.doOKAction()
            onCreated(issue)
        } catch (e: GitHubApiException) {
            setErrorText(e.error.toUserMessage())
        }
    }

    private fun templateCombo(): ComboBox<IssueTemplate?> = ComboBox<IssueTemplate?>((listOf(null) + form.templates).toTypedArray()).apply {
        renderer = object : ColoredListCellRenderer<IssueTemplate?>() {
            override fun customizeCellRenderer(list: JList<out IssueTemplate?>, value: IssueTemplate?, index: Int, selected: Boolean, hasFocus: Boolean) {
                append(value?.name ?: MyMessageBundle.message("issue.create.template.none"))
                value?.about?.takeIf { it.isNotBlank() && index != -1 }?.let { append("  $it", com.intellij.ui.SimpleTextAttributes.GRAYED_ATTRIBUTES) }
            }
        }
        addActionListener {
            form.applyTemplate(selectedItem as? IssueTemplate)
            if (titleField.text != form.title) titleField.text = form.title
            if (bodyEditor.text != form.body) bodyEditor.text = form.body
            refreshPickers()
        }
    }

    private fun pickLabels() {
        val byId = form.labels.associateBy { it.id }
        ChooserPopups.multiSelect(labelsLink, MyMessageBundle.message("issue.detail.sidebar.labels"), form.labels.map { it.id },
            form.labelIds, { byId.getValue(it).name }) {
            form.labelIds = it
            refreshPickers()
        }
    }

    private fun pickAssignees() {
        val users = form.users.filter { it.id != null }
        val byId = users.associateBy { it.id!! }
        ChooserPopups.multiSelect(assigneesLink, MyMessageBundle.message("issue.filter.assignee"), users.map { it.id!! },
            form.assigneeIds, { byId.getValue(it).login }) {
            form.assigneeIds = it
            refreshPickers()
        }
    }

    private fun pickMilestone() {
        val none = MyMessageBundle.message("issue.filter.no.milestone")
        val choices: List<Pair<String?, String>> = listOf(null to none) + form.milestones.map { it.id to it.title }
        ChooserPopups.singleSelect(milestoneLink, MyMessageBundle.message("issue.filter.milestone"), choices, { it.second }) {
            form.milestoneId = it.first
            refreshPickers()
        }
    }

    private fun refreshPickers() {
        val none = MyMessageBundle.message("issue.create.picker.none")
        labelsLink.text = form.labels.filter { it.id in form.labelIds }.joinToString(", ") { it.name }.ifEmpty { none }
        assigneesLink.text = form.users.filter { it.id in form.assigneeIds }.joinToString(", ") { it.login }.ifEmpty { none }
        milestoneLink.text = form.milestones.firstOrNull { it.id == form.milestoneId }?.title ?: none
    }
}
