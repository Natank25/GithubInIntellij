package io.github.natank25.pullrequests.review

import com.intellij.collaboration.ui.codereview.diff.viewer.showCodeReview
import com.intellij.collaboration.ui.codereview.editor.CodeReviewComponentInlayRenderer
import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.requests.ContentDiffRequest
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.tools.util.base.DiffViewerBase
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import io.github.natank25.PluginScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shows a pull request's review threads under their lines in diffs opened from the Files Changed tab, and lets the
 * user comment on the diff's lines, through `collaborationTools` (the bundled GitHub plugin's review UI): the
 * gutter's "+" and comment toggle, and the inlays for side-by-side and unified viewers.
 */
class ReviewDiffExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        val info = request.getUserData(ReviewDiffInfo.KEY) ?: return
        val project = context.project ?: return
        if (viewer !is DiffViewerBase) return
        val texts = (request as? ContentDiffRequest)?.contents?.takeIf { it.size == 2 }
            ?.map { (it as? DocumentContent)?.document?.immutableCharSequence ?: "" }

        val scope = project.service<PluginScope>().childScope()
        Disposer.register(viewer) { scope.cancel() }
        val threads = project.service<ReviewThreads>()
        val components = ReviewInlayComponents(project, info)
        scope.launch(Dispatchers.EDT) {
            val commentable = texts?.let { (left, right) -> withContext(Dispatchers.Default) { CommentableLines.compare(left, right) } }
            val state = threads.state(info.repo, info.number)
            val drafts = threads.drafts(info.repo, info.number)
            val pendingReview = state.map { it.pendingReview }.stateIn(scope, SharingStarted.Eagerly, state.value.pendingReview)
            viewer.showCodeReview({ locationToLine, lineToLocation ->
                ReviewDiffModel(
                    this, info.path,
                    state.map { it.threads }.stateIn(this, SharingStarted.Eagerly, state.value.threads),
                    drafts, commentable, locationToLine, lineToLocation,
                    onNewComment = { side, line, startLine -> threads.startDraft(info.repo, info.number, info.path, side, line, startLine) },
                    onCancelComment = { side, line ->
                        drafts.value.firstOrNull { it.path == info.path && it.side == side && it.line == line && it.text.value.isBlank() }
                            ?.let { threads.cancelDraft(info.repo, info.number, it) }
                    },
                )
            }) { inlay: ReviewInlay ->
                CodeReviewComponentInlayRenderer(when (inlay) {
                    is ReviewInlay.Thread -> components.thread(this, inlay)
                    is ReviewInlay.NewComment -> components.newComment(this, inlay, pendingReview)
                })
            }
        }
    }
}
