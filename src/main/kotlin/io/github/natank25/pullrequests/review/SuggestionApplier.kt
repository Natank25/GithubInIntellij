package io.github.natank25.pullrequests.review

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.ReadonlyStatusHandler
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.ReviewThread
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.issues.vcs.IssueBranches
import io.github.natank25.repo.GitHubRepoContext

/**
 * Applies a suggested change to the local file, like the bundled GitHub plugin (GitHub's own button commits it
 * instead): the commented lines are replaced in one undoable command, and the user commits when ready. Only on the
 * pull request's checked-out branch, so the edit lands on the code that was reviewed.
 */
internal object SuggestionApplier {
    fun apply(project: Project, info: ReviewDiffInfo, thread: ReviewThread, suggested: List<String>) {
        val current = project.service<IssueBranches>().currentIssue.value
        if (current == null || !current.isPullRequest || current.repo != info.repo || current.number != info.number) {
            return warn(project, MyMessageBundle.message("pr.review.suggestion.not.checked.out", info.number))
        }
        val end = thread.line ?: return warn(project, MyMessageBundle.message("pr.review.suggestion.outdated"))
        val root = project.service<GitHubRepoContext>().gitRepositoryFor(info.repo)?.root
        val file = root?.findFileByRelativePath(thread.path) ?: return warn(project, MyMessageBundle.message("pr.review.suggestion.no.file", thread.path))
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return warn(project, MyMessageBundle.message("pr.review.suggestion.no.file", thread.path))
        if (ReadonlyStatusHandler.getInstance(project).ensureFilesWritable(listOf(file)).hasReadonlyFiles()) return

        val start = thread.startLine ?: end
        val range = SuggestedChanges.locate(document.text.split("\n"), (start - 1)..(end - 1), SuggestedChanges.commentedLines(thread))
            ?: return warn(project, MyMessageBundle.message("pr.review.suggestion.moved"))
        WriteCommandAction.runWriteCommandAction(project, MyMessageBundle.message("pr.review.suggestion.command"), null, {
            replaceLines(document, range, suggested)
        })
        OpenFileDescriptor(project, file, minOf(range.first, document.lineCount - 1).coerceAtLeast(0), 0).navigate(true)
    }

    /** Replaces [range]'s lines (0-based) by [suggested]; nothing suggested deletes them with their line ends. */
    internal fun replaceLines(document: Document, range: IntRange, suggested: List<String>) {
        val from = document.getLineStartOffset(range.first)
        if (suggested.isNotEmpty()) {
            document.replaceString(from, document.getLineEndOffset(range.last), suggested.joinToString("\n"))
            return
        }
        val isLast = range.last + 1 >= document.lineCount
        val to = if (isLast) document.getLineEndOffset(range.last) else document.getLineStartOffset(range.last + 1)
        document.deleteString(if (isLast && range.first > 0) document.getLineEndOffset(range.first - 1) else from, to)
    }

    private fun warn(project: Project, text: String) {
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(MyMessageBundle.message("pr.review.suggestion.failed"), text, NotificationType.WARNING).notify(project)
    }
}
