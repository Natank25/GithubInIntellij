package io.github.natank25.pullrequests.review

import com.intellij.collaboration.ui.codereview.editor.CodeReviewComponentInlayRenderer
import com.intellij.collaboration.ui.codereview.editor.CodeReviewEditorGutterControlsRenderer
import com.intellij.collaboration.ui.codereview.editor.ReviewInEditorUtil
import com.intellij.collaboration.ui.codereview.editor.renderInlays
import com.intellij.diff.util.Side
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.EditorKind
import com.intellij.openapi.editor.event.EditorFactoryEvent
import com.intellij.openapi.editor.event.EditorFactoryListener
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vcs.changes.Change
import com.intellij.util.containers.HashingStrategy
import git4idea.changes.GitChangeUtils
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.issues.vcs.CurrentIssue
import io.github.natank25.issues.vcs.IssueBranches
import io.github.natank25.pullrequests.PullRequestsChangedListener
import io.github.natank25.pullrequests.PullRequestsRepository
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.ui.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Review mode: while the checked-out branch belongs to a pull request (see [IssueBranches.currentIssue]) and the
 * mode is on, files the pull request changed show its review in their normal editor tabs: threads under their
 * lines, the gutter's "+" and comment toggle, as in the Files Changed diffs. Lines are the head's (RIGHT side),
 * kept in place while the file is edited ([LocalEdits]); comments go only on lines of the pull request's diff that
 * the user hasn't changed. Built from `collaborationTools`' editor pieces, like [ReviewDiffExtension].
 */
@Service(Service.Level.PROJECT)
class ReviewMode(private val project: Project, private val scope: CoroutineScope) : Disposable {
    /** The pull request under review and its changed files by path, once loaded. */
    data class Session(val info: ReviewDiffInfo, val root: String, val changes: Map<String, Change>)

    sealed interface Status {
        /** The branch doesn't belong to a pull request. */
        data object None : Status
        data class Off(val number: Int) : Status
        data class Loading(val number: Int) : Status
        data class Active(val session: Session) : Status
        data class Failed(val number: Int, val message: String) : Status
    }

    private val properties get() = PropertiesComponent.getInstance(project)
    private val _enabled = MutableStateFlow(properties.getBoolean(ENABLED_KEY, true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _status = MutableStateFlow<Status>(Status.None)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val reloads = MutableStateFlow(0)
    private val attached = mutableMapOf<Editor, Job>()

    /** The pull request of the checked-out branch, or null. */
    val currentPullRequest: StateFlow<CurrentIssue?> = project.service<IssueBranches>().currentIssue
        .map { it?.takeIf(CurrentIssue::isPullRequest) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        EditorFactory.getInstance().addEditorFactoryListener(object : EditorFactoryListener {
            override fun editorCreated(event: EditorFactoryEvent) {
                (status.value as? Status.Active)?.let { attach(event.editor, it.session) }
            }

            override fun editorReleased(event: EditorFactoryEvent) {
                attached.remove(event.editor)?.cancel()
            }
        }, this)
        project.messageBus.connect(scope).subscribe(PullRequestsChangedListener.TOPIC, PullRequestsChangedListener { repo, number ->
            val current = currentPullRequest.value ?: return@PullRequestsChangedListener
            if (repo == current.repo && (number == null || number == current.number)) reloads.update { it + 1 }
        })
        scope.launch {
            combine(currentPullRequest, enabled, reloads) { pr, on, _ -> pr to on }.collectLatest { (pr, on) ->
                val previous = (_status.value as? Status.Active)?.session
                val next = when {
                    pr == null -> Status.None
                    !on -> Status.Off(pr.number)
                    else -> {
                        if (previous == null) _status.value = Status.Loading(pr.number)
                        load(pr.repo, pr.number)
                    }
                }
                // Comments and other changes reload too; editors keep their review (and open drafts) unless the head moved.
                val session = (next as? Status.Active)?.session
                if (previous != null && session != null && previous.info == session.info) return@collectLatest
                _status.value = next
                withContext(Dispatchers.EDT) { reattachAll() }
            }
        }
    }

    fun setEnabled(on: Boolean) {
        properties.setValue(ENABLED_KEY, on, true)
        _enabled.value = on
    }

    private val _showResolved = MutableStateFlow(properties.getBoolean(SHOW_RESOLVED_KEY, false))

    /** Resolved conversations shown too, not only the unresolved ones. */
    val showResolved: StateFlow<Boolean> = _showResolved.asStateFlow()

    fun setShowResolved(show: Boolean) {
        properties.setValue(SHOW_RESOLVED_KEY, show, false)
        _showResolved.value = show
    }

    /** The active review's session when [editor] shows one of the pull request's changed files, else null. */
    fun sessionFor(editor: Editor): Session? {
        val session = (status.value as? Status.Active)?.session ?: return null
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return null
        val path = FileUtil.getRelativePath(session.root, file.path, '/') ?: return null
        return session.takeIf { path in it.changes }
    }

    private suspend fun load(repo: RepoCoordinates, number: Int): Status {
        val (gitRepo, remote) = project.service<GitHubRepoContext>().gitRemoteFor(repo)
            ?: return Status.Failed(number, "no local clone")
        val detail = try {
            project.service<PullRequestsRepository>().pullRequestDetail(repo, number)
        } catch (e: GitHubApiException) {
            return Status.Failed(number, e.error.toUserMessage())
        }
        val loader = PullRequestChangesLoader(GitCliRunner(project, gitRepo, remote), remote.name) { from, to ->
            withContext(Dispatchers.IO) { GitChangeUtils.getDiff(gitRepo, from, to, true)?.toList() ?: error("git diff $from $to failed") }
        }
        val pr = detail.pullRequest
        return when (val result = loader.load(number, pr.baseRefName, detail.baseRefOid, detail.headRefOid, ChangesScope.All)) {
            is ChangesResult.Loaded -> {
                val root = gitRepo.root.path
                val changes = result.changes.filter { it.afterRevision != null }.associateBy { change ->
                    FileUtil.getRelativePath(root, change.afterRevision!!.file.path, '/') ?: ""
                }
                project.service<ReviewThreads>().state(repo, number)
                Status.Active(Session(ReviewDiffInfo(repo, number, "", pr.id, detail.headRefOid), root, changes))
            }
            is ChangesResult.Failed -> Status.Failed(number, result.message)
            ChangesResult.NoLocalRepository -> Status.Failed(number, "no local clone")
        }
    }

    private fun reattachAll() {
        attached.values.forEach { it.cancel() }
        attached.clear()
        val session = (status.value as? Status.Active)?.session ?: return
        EditorFactory.getInstance().allEditors.forEach { attach(it, session) }
    }

    private fun attach(editor: Editor, session: Session) {
        if (editor !is EditorEx || editor.project != project || editor.editorKind != EditorKind.MAIN_EDITOR || editor in attached) return
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val path = FileUtil.getRelativePath(session.root, file.path, '/') ?: return
        val change = session.changes[path] ?: return
        attached[editor] = scope.launch(Dispatchers.EDT) { showReview(editor, session.info.copy(path = path), change) }
    }

    private suspend fun showReview(editor: EditorEx, info: ReviewDiffInfo, change: Change): Nothing = kotlinx.coroutines.coroutineScope {
        val (head, base) = withContext(Dispatchers.IO) {
            change.afterRevision?.content.orEmpty() to change.beforeRevision?.content.orEmpty()
        }
        val commentable = withContext(Dispatchers.Default) { CommentableLines.compare(base, head) }
        val edits = MutableStateFlow(LocalEdits.NONE)
        val mappingChanges = MutableStateFlow(0)
        launch {
            ReviewInEditorUtil.trackDocumentDiffSync(head, editor.document) { ranges ->
                edits.value = LocalEdits(ranges.map { LocalEdits.Range(it.start1, it.end1, it.start2, it.end2) })
                mappingChanges.update { it + 1 }
            }
        }
        val threads = project.service<ReviewThreads>()
        val state = threads.state(info.repo, info.number)
        val drafts = threads.drafts(info.repo, info.number)
        val pendingReview = state.map { it.pendingReview }.stateIn(this, SharingStarted.Eagerly, state.value.pendingReview)
        val model = ReviewDiffModel(
            this, info.path,
            state.map { it.threads }.stateIn(this, SharingStarted.Eagerly, state.value.threads),
            drafts, commentable,
            locationToLine = { (side, line) -> if (side == Side.RIGHT) edits.value.headToDocument(line) else null },
            lineToLocation = { line -> edits.value.documentToHead(line)?.let { Side.RIGHT to it } },
            onNewComment = { side, line, startLine -> threads.startDraft(info.repo, info.number, info.path, side, line, startLine) },
            onCancelComment = { side, line ->
                drafts.value.firstOrNull { it.path == info.path && it.side == side && it.line == line && it.text.value.isBlank() }
                    ?.let { threads.cancelDraft(info.repo, info.number, it) }
            },
            mappingChanges = mappingChanges,
            showResolved = showResolved,
        )
        val components = ReviewInlayComponents(project, info)
        launch { CodeReviewEditorGutterControlsRenderer.render(model, editor) }
        launch {
            editor.renderInlays(model.inlays, InlayKeys) { inlay ->
                CodeReviewComponentInlayRenderer(when (inlay) {
                    is ReviewInlay.Thread -> components.thread(this, inlay)
                    is ReviewInlay.NewComment -> components.newComment(this, inlay, pendingReview)
                })
            }
        }
        awaitCancellation()
    }

    /** Inlays are the same while their key (thread or draft ID) is. */
    private object InlayKeys : HashingStrategy<ReviewInlay> {
        override fun hashCode(value: ReviewInlay?): Int = value?.key?.hashCode() ?: 0
        override fun equals(a: ReviewInlay?, b: ReviewInlay?): Boolean = a?.key == b?.key
    }

    override fun dispose() = Unit

    private companion object {
        const val ENABLED_KEY = "GHInPlace.ReviewMode.Enabled"
        const val SHOW_RESOLVED_KEY = "GHInPlace.ReviewMode.ShowResolved"
    }
}
