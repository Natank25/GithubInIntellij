package io.github.natank25.issues.vcs

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vcs.changes.LocalChangeList
import com.intellij.openapi.vcs.changes.ui.CommitMessageProvider
import com.intellij.openapi.vcs.ui.CommitMessage
import com.intellij.psi.PsiFile
import io.github.natank25.PluginScope
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.model.Issue
import io.github.natank25.issues.IssuesRepository
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubIssuesSettings
import io.github.natank25.ui.GHInPlaceIcons
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/** Starts the commit message with an empty subject line and `Closes #N` when the branch belongs to issue N. */
class ClosesIssueCommitMessageProvider : CommitMessageProvider {
    override fun getCommitMessage(forChangelist: LocalChangeList, project: Project): String? {
        if (!service<GitHubIssuesSettings>().state.addClosesLine) return null
        val issue = project.service<IssueBranches>().currentIssue.value?.takeUnless { it.isPullRequest } ?: return null
        return IssueReferences.closesMessage(issue.number)
    }
}

/**
 * Open issues for `#` completion in commit messages. Completion runs under a read lock and must not wait for
 * the network, so it only reads what [prefetch] loaded.
 */
internal object OpenIssuesSnapshot {
    private val issues = ConcurrentHashMap<String, List<Issue>>()

    fun get(project: Project): List<Issue>? =
        project.service<GitHubRepoContext>().selected.value?.let { issues[it.toKey()] }

    fun prefetch(project: Project) {
        val repo = project.service<GitHubRepoContext>().selected.value ?: return
        project.service<PluginScope>().scope.launch {
            try {
                issues[repo.toKey()] = project.service<IssuesRepository>().recentOpenIssues(repo)
            } catch (_: GitHubApiException) {
                // No completion items; the commit dialog works as usual.
            }
        }
    }
}

class IssueReferenceCompletionContributor : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        val document = parameters.editor.document
        if (!CommitMessage.isCommitMessage(document)) return
        val project = parameters.editor.project ?: return
        val prefix = IssueReferences.prefixAt(document.charsSequence, parameters.offset) ?: return
        val issues = OpenIssuesSnapshot.get(project)
        OpenIssuesSnapshot.prefetch(project)
        if (issues == null) return
        val matching = result.withPrefixMatcher(IssuePrefixMatcher(prefix))
        for (issue in issues) {
            matching.addElement(
                LookupElementBuilder.create(issue, "#${issue.number}")
                    .withLookupString("#${issue.title}")
                    .withTailText("  ${issue.title}", true)
                    .withIcon(GHInPlaceIcons.forIssue(issue))
                    .withTypeText(issue.author?.login)
            )
        }
        matching.stopHere()
    }
}

/** Opens `#` completion as soon as `#` is typed in a commit message. */
class IssueReferenceTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped != '#' || !CommitMessage.isCommitMessage(editor.document)) return Result.CONTINUE
        OpenIssuesSnapshot.prefetch(project)
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }
}
