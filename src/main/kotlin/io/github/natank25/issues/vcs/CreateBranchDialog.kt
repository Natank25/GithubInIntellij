package io.github.natank25.issues.vcs

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.platform.ide.progress.runWithModalProgressBlocking
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.COLUMNS_LARGE
import com.intellij.ui.dsl.builder.panel
import com.intellij.ui.dsl.builder.columns
import com.intellij.ui.layout.selected
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.repo.GitRepository
import git4idea.validators.GitRefNameValidator
import io.github.natank25.MyMessageBundle
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.DateFormats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.swing.JComponent
import javax.swing.JList

/**
 * "Create Branch for #N": the branch name (proposed from the pattern, editable) and what it starts from: the
 * current commit, a local or remote branch, or a commit (typed, or picked from recent ones). After OK, [name],
 * [base] and [baseHash] say what to create; the base is resolved to a commit before the dialog closes.
 */
class CreateBranchDialog(
    private val project: Project,
    private val repository: GitRepository,
    issueNumber: Int,
    proposedName: String,
) : DialogWrapper(project) {

    private val nameField = JBTextField(proposedName)
    private val headRadio = JBRadioButton(headText(), true)
    private val branchRadio = JBRadioButton(MyMessageBundle.message("issue.branch.base.branch"))
    private val commitRadio = JBRadioButton(MyMessageBundle.message("issue.branch.base.commit"))
    private val branchCombo = branchCombo()
    private val commitField = JBTextField()

    var name: String = ""
        private set
    var base: BranchBase = BranchBase.Head
        private set
    var baseHash: String? = null
        private set

    init {
        title = MyMessageBundle.message("issue.branch.title", issueNumber)
        setOKButtonText(MyMessageBundle.message("issue.branch.ok"))
        commitField.emptyText.text = MyMessageBundle.message("issue.branch.base.commit.empty")
        init()
        initValidation()
    }

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("issue.branch.name")) {
            cell(nameField).align(AlignX.FILL).columns(COLUMNS_LARGE).focused()
        }
        buttonsGroup(MyMessageBundle.message("issue.branch.base")) {
            row { cell(headRadio) }
            row {
                cell(branchRadio)
                cell(branchCombo).align(AlignX.FILL).enabledIf(branchRadio.selected)
            }
            row {
                cell(commitRadio)
                cell(commitField).align(AlignX.FILL).enabledIf(commitRadio.selected)
                button(MyMessageBundle.message("issue.branch.base.commit.choose")) { chooseCommit(it.source as JComponent) }
                    .enabledIf(commitRadio.selected)
            }
        }
        if (branchCombo.itemCount == 0) branchRadio.isEnabled = false
    }

    override fun getPreferredFocusedComponent(): JComponent = nameField

    override fun doValidate(): ValidationInfo? {
        val name = nameField.text.trim()
        return when {
            name.isEmpty() || !GitRefNameValidator.getInstance().checkInput(name) ->
                ValidationInfo(MyMessageBundle.message("issue.branch.invalid"), nameField)
            repository.branches.findLocalBranch(name) != null -> ValidationInfo(MyMessageBundle.message("issue.branch.exists", name), nameField)
            commitRadio.isSelected && commitField.text.isBlank() -> ValidationInfo(MyMessageBundle.message("issue.branch.base.commit.missing"), commitField)
            else -> null
        }
    }

    override fun doOKAction() {
        val chosen: BranchBase = when {
            branchRadio.isSelected -> branchCombo.item ?: return
            commitRadio.isSelected -> BranchBase.Commit(commitField.text.trim())
            else -> BranchBase.Head
        }
        val hash = when (chosen) {
            BranchBase.Head -> repository.currentRevision
            is BranchBase.Branch -> repository.branches.findBranchByName(chosen.name)?.let { repository.branches.getHash(it) }?.asString()
            is BranchBase.Commit -> runWithModalProgressBlocking(project, MyMessageBundle.message("issue.branch.base.resolving")) {
                resolveCommit(chosen.revision)
            }
        }
        if (hash == null) {
            val field = if (chosen is BranchBase.Commit) commitField else nameField
            setErrorText(MyMessageBundle.message(if (chosen is BranchBase.Commit) "issue.branch.base.commit.unknown" else "issue.branch.base.no.commit"), field)
            return
        }
        name = nameField.text.trim()
        base = chosen
        baseHash = hash
        super.doOKAction()
    }

    private fun headText(): String {
        val revision = repository.currentRevision?.take(RecentCommit.SHORT_HASH)
        val branch = repository.currentBranchName
        return when {
            revision == null -> MyMessageBundle.message("issue.branch.base.head")
            branch == null -> MyMessageBundle.message("issue.branch.base.head.detached", revision)
            else -> MyMessageBundle.message("issue.branch.base.head.branch", branch, revision)
        }
    }

    private fun branchCombo(): ComboBox<BranchBase.Branch> {
        val branches = repository.branches
        val choices = BranchBases.branchChoices(branches.localBranches.map { it.name }, branches.remoteBranches.map { it.name })
        return ComboBox(choices.toTypedArray()).apply {
            isSwingPopup = false
            renderer = object : ColoredListCellRenderer<BranchBase.Branch>() {
                override fun customizeCellRenderer(list: JList<out BranchBase.Branch>, value: BranchBase.Branch?, index: Int, selected: Boolean, hasFocus: Boolean) {
                    if (value == null) return
                    icon = if (value.remote) AllIcons.Vcs.BranchNode else AllIcons.Vcs.Branch
                    append(value.name)
                }
            }
            BranchBases.preferredBranch(choices.filterNot { it.remote }.map { it.name }, choices.filter { it.remote }.map { it.name })
                ?.let { selectedItem = it }
        }
    }

    private fun chooseCommit(owner: JComponent) {
        val commits = runWithModalProgressBlocking(project, MyMessageBundle.message("issue.branch.base.commits.loading")) { recentCommits() }
        if (commits.isEmpty()) {
            setErrorText(MyMessageBundle.message("issue.branch.base.commits.none"), commitField)
            return
        }
        val dates = DateFormats.texts
        ChooserPopups.singleSelect(owner, MyMessageBundle.message("issue.branch.base.commits.title"), commits,
            text = { "${it.shortHash}  ${it.subject}  (${it.author}, ${dates.prettyDate(it.date)})" },
            icon = { AllIcons.Vcs.CommitNode },
        ) {
            commitField.text = it.hash
            commitRadio.isSelected = true
        }
    }

    private suspend fun recentCommits(): List<RecentCommit> = withContext(Dispatchers.IO) {
        val handler = GitLineHandler(project, repository.root, GitCommand.LOG).apply {
            setSilent(true)
            addParameters(BranchBases.logArgs(RECENT_COMMITS))
        }
        val result = Git.getInstance().runCommand(handler)
        if (result.success()) BranchBases.parseLog(result.output) else emptyList()
    }

    /** The full hash of [revision] if it names a commit here, else null. */
    private suspend fun resolveCommit(revision: String): String? = withContext(Dispatchers.IO) {
        if (revision.startsWith("-")) return@withContext null
        val handler = GitLineHandler(project, repository.root, GitCommand.REV_PARSE).apply {
            setSilent(true)
            addParameters("--verify", "--quiet", "$revision^{commit}")
        }
        val result = Git.getInstance().runCommand(handler)
        result.output.firstOrNull()?.trim()?.takeIf { result.success() && it.length >= 40 }
    }

    private companion object {
        const val RECENT_COMMITS = 200
    }
}
