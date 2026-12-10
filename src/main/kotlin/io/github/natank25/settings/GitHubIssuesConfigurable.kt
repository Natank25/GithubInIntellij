package io.github.natank25.settings

import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import io.github.natank25.MyMessageBundle
import io.github.natank25.issues.vcs.BranchNaming

/** Settings > Tools > GH InPlace > Issues. */
class GitHubIssuesConfigurable : BoundConfigurable(MyMessageBundle.message("settings.issues.display.name")) {
    private val settings get() = service<GitHubIssuesSettings>().state

    override fun createPanel(): DialogPanel = panel {
        row(MyMessageBundle.message("settings.issues.branch.pattern")) {
            textField()
                .bindText({ settings.branchNamePattern ?: BranchNaming.DEFAULT_PATTERN }, { settings.branchNamePattern = it.trim() })
                .align(AlignX.FILL)
                .validationOnInput { field ->
                    when (BranchNaming.patternProblem(field.text.trim())) {
                        BranchNaming.PatternProblem.NO_NUMBER -> error(MyMessageBundle.message("settings.issues.branch.pattern.no.number", "{number}"))
                        BranchNaming.PatternProblem.REPEATED_NUMBER -> error(MyMessageBundle.message("settings.issues.branch.pattern.repeated", "{number}"))
                        null -> null
                    }
                }
                .validationOnApply { field ->
                    if (BranchNaming.patternProblem(field.text.trim()) != null) error(MyMessageBundle.message("settings.issues.branch.pattern.no.number", "{number}")) else null
                }
                .comment(MyMessageBundle.message("settings.issues.branch.pattern.comment", "{number}", "{title}",
                    BranchNaming.branchName(BranchNaming.DEFAULT_PATTERN, 17, "Crash when opening settings")))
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
    }
}
