package io.github.natank25.pullrequests.edit

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.MergeMethod
import io.github.natank25.api.model.MergeRequest
import io.github.natank25.api.model.PullRequestDetail
import io.github.natank25.ui.plainForSwing
import javax.swing.JComponent
import javax.swing.JList

/**
 * "Merge Pull Request": the method (only those the repository allows; the last one used comes first), the commit
 * title and message (empty for GitHub's default; a rebase has neither) and, for a branch of this repository,
 * whether to delete it afterwards. A plain-text dialog, so it may be modal. After OK, [request] and
 * [deleteBranch] say what to do.
 */
class MergeDialog(
    project: Project,
    private val repo: RepoCoordinates,
    private val detail: PullRequestDetail,
) : DialogWrapper(project) {
    private val pr = detail.pullRequest
    private val methods = MergeOptions.methods(detail.repositorySettings)
    private val methodCombo = ComboBox(methods.toTypedArray()).apply {
        renderer = object : ColoredListCellRenderer<MergeMethod>() {
            override fun customizeCellRenderer(list: JList<out MergeMethod>, value: MergeMethod?, index: Int, selected: Boolean, hasFocus: Boolean) {
                value?.let { append(methodText(it)) }
            }
        }
        selectedItem = MergeOptions.initial(methods, remembered(), detail.repositorySettings.defaultMergeMethod)
    }
    private val titleField = JBTextField()
    private val messageArea = JBTextArea(5, 0).apply {
        lineWrap = true
        wrapStyleWord = true
        emptyText.text = MyMessageBundle.message("pr.merge.message.default")
    }
    private val headOwner = detail.headRepository?.nameWithOwner?.substringBefore('/')
    private val offerDelete = detail.headRefId != null && !detail.repositorySettings.deleteBranchOnMerge &&
        PullRequestAvailability.isSameRepository(detail, repo)
    private val deleteCheckBox = JBCheckBox(MyMessageBundle.message("pr.merge.delete.branch", plainForSwing(pr.headRefName)))

    /** The title proposed for the current method; replaced on a method change unless the user edited it. */
    private var proposedTitle: String = ""

    lateinit var request: MergeRequest
        private set
    var deleteBranch: Boolean = false
        private set

    init {
        title = MyMessageBundle.message("pr.merge.title", pr.number)
        setOKButtonText(MyMessageBundle.message("pr.merge.ok"))
        methodCombo.addActionListener { methodChanged() }
        methodChanged()
        init()
    }

    private val method: MergeMethod get() = methodCombo.item ?: methods.first()

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("pr.merge.method")) { cell(methodCombo) }
        row(MyMessageBundle.message("pr.merge.commit.title")) {
            cell(titleField).align(AlignX.FILL).columns(COLUMNS_LARGE)
        }
        row(MyMessageBundle.message("pr.merge.commit.message")) {
            cell(JBScrollPane(messageArea).apply { preferredSize = JBUI.size(480, 110) }).align(AlignX.FILL)
        }
        if (offerDelete) row { cell(deleteCheckBox) }
    }

    override fun getPreferredFocusedComponent(): JComponent = methodCombo

    override fun doValidate(): ValidationInfo? =
        if (methods.isEmpty()) ValidationInfo(MyMessageBundle.message("pr.merge.no.methods")) else null

    override fun doOKAction() {
        val chosen = method
        PropertiesComponent.getInstance().setValue(REMEMBERED_METHOD, chosen.name)
        request = MergeRequest(
            method = chosen,
            title = titleField.text.trim().takeIf { chosen != MergeMethod.REBASE && it.isNotEmpty() },
            body = messageArea.text.trim().takeIf { chosen != MergeMethod.REBASE && it.isNotEmpty() },
            expectedHeadOid = detail.headRefOid,
        )
        deleteBranch = offerDelete && deleteCheckBox.isSelected
        super.doOKAction()
    }

    private fun methodChanged() {
        val rebase = method == MergeMethod.REBASE
        val proposed = MergeOptions.defaultTitle(method, pr, repo, headOwner).orEmpty()
        if (titleField.text == proposedTitle) titleField.text = proposed
        proposedTitle = proposed
        titleField.isEnabled = !rebase
        messageArea.isEnabled = !rebase
    }

    private fun methodText(method: MergeMethod): String = when (method) {
        MergeMethod.MERGE -> MyMessageBundle.message("pr.merge.method.merge")
        MergeMethod.SQUASH -> MyMessageBundle.message("pr.merge.method.squash")
        MergeMethod.REBASE -> MyMessageBundle.message("pr.merge.method.rebase")
    }

    private fun remembered(): MergeMethod? =
        PropertiesComponent.getInstance().getValue(REMEMBERED_METHOD)?.let { name -> MergeMethod.entries.firstOrNull { it.name == name } }

    private companion object {
        const val REMEMBERED_METHOD = "GHInPlace.PullRequest.MergeMethod"
    }
}
