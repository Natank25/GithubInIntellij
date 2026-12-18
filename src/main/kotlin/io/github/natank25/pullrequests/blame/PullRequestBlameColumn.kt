package io.github.natank25.pullrequests.blame

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vcs.actions.ShowAnnotateOperationsPopup
import com.intellij.openapi.vcs.annotate.AnnotationGutterActionProvider
import com.intellij.openapi.vcs.annotate.AnnotationGutterColumnProvider
import com.intellij.openapi.vcs.annotate.FileAnnotation
import com.intellij.openapi.vcs.annotate.LineAnnotationAspect
import com.intellij.openapi.vcs.annotate.LineAnnotationAspectAdapter
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.CommitPullRequest
import io.github.natank25.api.model.PullRequestState
import io.github.natank25.pullrequests.detail.PullRequestEditorOpener
import java.awt.Cursor

/** "Annotate with Git Blame"'s "Pull Request" column: `#N` on each line a pull request brought in; a click opens its tab. */
class PullRequestBlameColumn(private val project: Project, private val annotation: FileAnnotation, val repo: RepoCoordinates) :
    LineAnnotationAspectAdapter(ID, MyMessageBundle.message("blame.column"), true) {

    /** By full commit hash. */
    @Volatile
    var pullRequests: Map<String, CommitPullRequest> = emptyMap()

    /** The pull request of annotation line [line]. */
    fun pullRequestAt(line: Int): CommitPullRequest? =
        if (line < 0) null else annotation.getLineRevisionNumber(line)?.asString()?.let { pullRequests[it] }

    override fun getValue(line: Int): String = pullRequestAt(line)?.let { "#${it.number}" }.orEmpty()

    override fun getTooltipText(line: Int): String? {
        val pr = pullRequestAt(line) ?: return null
        val state = when (pr.state) {
            PullRequestState.MERGED -> MyMessageBundle.message("blame.state.merged")
            PullRequestState.OPEN -> MyMessageBundle.message("blame.state.open")
            PullRequestState.CLOSED -> MyMessageBundle.message("blame.state.closed")
            null -> null
        }
        val head = listOfNotNull("#${pr.number}", pr.title?.let(StringUtil::escapeXmlEntities), state?.let { "($it)" }).joinToString(" ")
        return "<html>${MyMessageBundle.message("blame.tooltip", head)}</html>"
    }

    override fun getCursor(line: Int): Cursor =
        if (pullRequestAt(line) != null) Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) else Cursor.getDefaultCursor()

    override fun showAffectedPaths(line: Int) {
        pullRequestAt(line)?.let { PullRequestEditorOpener.open(project, repo, it.number) }
    }

    companion object {
        const val ID = "GHInPlace.PullRequest"

        /** GitHub's answers over the subjects': a commit GitHub knows without a pull request has none. */
        fun merge(fromSubjects: Map<String, CommitPullRequest>, fromGitHub: Map<String, CommitPullRequest?>): Map<String, CommitPullRequest> =
            (fromSubjects - fromGitHub.keys) + fromGitHub.mapNotNull { (oid, pr) -> pr?.let { oid to it } }
    }
}

class PullRequestBlameColumnProvider : AnnotationGutterColumnProvider {
    override fun createColumn(annotation: FileAnnotation): LineAnnotationAspect? =
        annotation.project.service<BlamePullRequests>().createColumn(annotation)
}

/** "Open Pull Request #N" in the blame's menu, for the line clicked. */
class OpenBlamePullRequestActionProvider : AnnotationGutterActionProvider {
    override fun createAction(annotation: FileAnnotation): AnAction = object : DumbAwareAction() {
        override fun getActionUpdateThread() = ActionUpdateThread.BGT

        private fun pullRequest(e: AnActionEvent): Pair<PullRequestBlameColumn, CommitPullRequest>? {
            val column = annotation.project.service<BlamePullRequests>().columnFor(annotation) ?: return null
            val pr = column.pullRequestAt(ShowAnnotateOperationsPopup.getAnnotationLineNumber(e.dataContext)) ?: return null
            return column to pr
        }

        override fun update(e: AnActionEvent) {
            val pr = pullRequest(e)?.second
            e.presentation.isEnabledAndVisible = pr != null
            if (pr != null) e.presentation.text = MyMessageBundle.message("blame.open", pr.number.toString())
        }

        override fun actionPerformed(e: AnActionEvent) {
            val (column, pr) = pullRequest(e) ?: return
            PullRequestEditorOpener.open(annotation.project, column.repo, pr.number)
        }
    }
}
