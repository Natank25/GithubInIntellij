package io.github.natank25.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.layout.ValidationInfoBuilder
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import io.github.natank25.MyMessageBundle
import io.github.natank25.issues.vcs.BranchNameValues
import io.github.natank25.issues.vcs.BranchNaming
import io.github.natank25.pullrequests.checkout.CheckoutPlans
import javax.swing.JLabel
import javax.swing.event.DocumentEvent

/** Settings > Tools > GH InPlace > Issues. */
class GitHubIssuesConfigurable : BoundConfigurable(MyMessageBundle.message("settings.issues.display.name")) {
    private val settings get() = service<GitHubIssuesSettings>().state

    override fun createPanel(): DialogPanel = panel {
        lateinit var preview: JLabel
        row(MyMessageBundle.message("settings.issues.branch.pattern")) {
            textField()
                .bindText({ settings.branchNamePattern ?: BranchNaming.DEFAULT_PATTERN }, { settings.branchNamePattern = it.trim() })
                .align(AlignX.FILL)
                .validationOnInput { field -> patternError(field.text.trim()) ?: noNumberWarning(field.text.trim()) }
                .validationOnApply { field -> patternError(field.text.trim()) }
                .comment(MyMessageBundle.message("settings.issues.branch.pattern.comment",
                    BranchNaming.Placeholder.entries.joinToString(", ") { it.text }, BranchNaming.Placeholder.NUMBER.text))
                .applyToComponent {
                    document.addDocumentListener(object : DocumentAdapter() {
                        override fun textChanged(e: DocumentEvent) {
                            preview.text = previewText(text.trim())
                        }
                    })
                }
        }
        row("") {
            preview = label(previewText(settings.branchNamePattern ?: BranchNaming.DEFAULT_PATTERN)).component
        }
        row {
            checkBox(MyMessageBundle.message("settings.issues.link.branch"))
                .bindSelected({ settings.linkBranchOnGitHub }, { settings.linkBranchOnGitHub = it })
                .comment(MyMessageBundle.message("settings.issues.link.branch.comment"))
        }
        row {
            checkBox(MyMessageBundle.message("settings.issues.closes.line"))
                .bindSelected({ settings.addClosesLine }, { settings.addClosesLine = it })
        }
        row(MyMessageBundle.message("settings.pr.branch.pattern")) {
            textField()
                .bindText({ settings.pullRequestBranchPattern ?: CheckoutPlans.DEFAULT_PATTERN }, { settings.pullRequestBranchPattern = it.trim() })
                .validationOnInput { field -> prPatternError(field.text.trim()) }
                .validationOnApply { field -> prPatternError(field.text.trim()) }
                .comment(MyMessageBundle.message("settings.pr.branch.pattern.comment", BranchNaming.Placeholder.NUMBER.text))
        }
    }

    private fun ValidationInfoBuilder.prPatternError(pattern: String): ValidationInfo? =
        patternError(pattern) ?: if (BranchNaming.canReadBack(pattern)) null
            else error(MyMessageBundle.message("settings.pr.branch.pattern.no.number", BranchNaming.Placeholder.NUMBER.text))

    private fun ValidationInfoBuilder.patternError(pattern: String): ValidationInfo? {
        if (pattern.isEmpty()) return error(MyMessageBundle.message("settings.issues.branch.pattern.empty"))
        val unknown = BranchNaming.unknownPlaceholders(pattern)
        return if (unknown.isEmpty()) null else error(MyMessageBundle.message("settings.issues.branch.pattern.unknown", unknown.joinToString(", ")))
    }

    private fun ValidationInfoBuilder.noNumberWarning(pattern: String): ValidationInfo? =
        if (BranchNaming.canReadBack(pattern)) null
        else warning(MyMessageBundle.message("settings.issues.branch.pattern.no.number", BranchNaming.Placeholder.NUMBER.text))

    companion object {
        /** The sample issue the settings page shows the pattern on. */
        private val SAMPLE = BranchNameValues(
            number = 17, title = "Crash when opening settings", type = "Feature", labels = listOf("bug"), milestone = "v1.2",
            author = "octocat", assignee = "octocat", owner = "octo-org", repo = "hello-world",
        )

        internal fun previewText(pattern: String): String =
            MyMessageBundle.message("settings.issues.branch.pattern.preview", BranchNaming.branchName(pattern.ifBlank { BranchNaming.DEFAULT_PATTERN }, SAMPLE))
    }
}
