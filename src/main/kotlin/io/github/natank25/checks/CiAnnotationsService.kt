package io.github.natank25.checks

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import io.github.natank25.MyMessageBundle
import io.github.natank25.actions.JobLogs
import io.github.natank25.api.ActionsApi
import io.github.natank25.api.ChecksApi
import io.github.natank25.api.GitHubApiException
import io.github.natank25.api.GitHubRestClient
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.CheckRun
import io.github.natank25.auth.GitHubAuthService
import io.github.natank25.pullrequests.review.GitCliRunner
import io.github.natank25.pullrequests.review.GitRunner
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.CiAnnotationsSettings
import io.github.natank25.ui.notifyFailure
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/** What the editor shows for one file: [annotations] made on commit [sha], whose text of the file is [commitText]. */
class FileCiAnnotations(val repo: RepoCoordinates, val sha: String, val annotations: List<CiAnnotation>, val commitText: String?)

/**
 * The CI checks of the checked-out commit (or its upstream's, when GitHub doesn't have it) in the selected
 * repository, for [CiAnnotator]. Read at startup, when Git's state changes, and every 30 seconds while a check is
 * unfinished.
 */
@Service(Service.Level.PROJECT)
class CiAnnotationsService(private val project: Project, private val scope: CoroutineScope) {
    /** [commitTexts]: the annotated files' text at the commit, by path; missing when git couldn't read it. */
    data class Loaded(val repo: RepoCoordinates, val root: VirtualFile, val checks: CommitChecks, val commitTexts: Map<String, String>)

    private val _state = MutableStateFlow<Loaded?>(null)
    val state: StateFlow<Loaded?> = _state.asStateFlow()

    private val loaders = ConcurrentHashMap<RepoCoordinates, CiAnnotationsLoader>()
    private val texts = ConcurrentHashMap<Pair<String, String>, String>()
    private val reloads = Channel<Unit>(Channel.CONFLATED)
    private var started = false

    /** Starts following the selected repository and Git's state. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            reloads.consumeAsFlow().collectLatest {
                do {
                    reload()
                    val pending = _state.value?.checks?.pending == true
                    if (pending) delay(POLL_INTERVAL)
                } while (pending)
            }
        }
        scope.launch { project.service<GitHubRepoContext>().selected.collect { requestReload() } }
        project.messageBus.connect(scope).subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener { requestReload() })
    }

    /** Reads the checks again soon (settings changed, a job re-run). */
    fun requestReload() {
        reloads.trySend(Unit)
    }

    /** The annotations on [file], if it is in the repository whose checks are shown and any are on it. */
    fun annotationsFor(file: VirtualFile): FileCiAnnotations? {
        val loaded = _state.value ?: return null
        val path = VfsUtilCore.getRelativePath(file, loaded.root) ?: return null
        val annotations = loaded.checks.byPath[path] ?: return null
        return FileCiAnnotations(loaded.repo, loaded.checks.sha, annotations, loaded.commitTexts[path])
    }

    /** Re-runs [run]'s job (GitHub Actions only), then reads the checks again. */
    fun rerun(repo: RepoCoordinates, run: CheckRun) {
        scope.launch {
            try {
                actionsApi(repo).rerunJob(repo, run.id)
                delay(RERUN_DELAY)
                requestReload()
            } catch (e: GitHubApiException) {
                withContext(Dispatchers.EDT) { notifyFailure(project, MyMessageBundle.message("ci.rerun.failed", run.name), e.error) }
            }
        }
    }

    /** Opens [run]'s job log (GitHub Actions only) in an editor tab. */
    fun showLog(repo: RepoCoordinates, run: CheckRun) {
        scope.launch { JobLogs.open(project, actionsApi(repo), repo, run.id, run.name) }
    }

    /** Replaces what is shown; for tests. */
    internal fun setLoaded(loaded: Loaded?) {
        _state.value = loaded
    }

    private suspend fun reload() {
        val loaded = try {
            load()
        } catch (e: GitHubApiException) {
            thisLogger().info("CI annotations not read: ${e.error}")
            return
        }
        if (loaded == _state.value) return
        _state.value = loaded
        withContext(Dispatchers.EDT) {
            if (!project.isDisposed) DaemonCodeAnalyzer.getInstance(project).restart("GH InPlace CI annotations")
        }
    }

    private suspend fun load(): Loaded? {
        if (!service<CiAnnotationsSettings>().state.enabled) return null
        val context = project.service<GitHubRepoContext>()
        val repo = context.selected.value ?: return null
        val (gitRepo, remote) = context.gitRemoteFor(repo) ?: return null
        val head = gitRepo.currentRevision
        val upstream = gitRepo.currentBranch?.findTrackedBranch(gitRepo)?.let { gitRepo.branches.getHash(it)?.asString() }
        val commits = listOfNotNull(head, upstream)
        if (commits.isEmpty()) return null
        val loader = loaders.computeIfAbsent(repo) { CiAnnotationsLoader(source(it)) }
        val checks = loader.load(commits) ?: return null
        texts.keys.removeIf { it.first != checks.sha }
        val git = GitCliRunner(project, gitRepo, remote)
        val commitTexts = checks.byPath.keys.mapNotNull { path -> commitText(git, checks.sha, path)?.let { path to it } }.toMap()
        return Loaded(repo, gitRepo.root, checks, commitTexts)
    }

    /** [path]'s text at [sha]; null when it isn't a file there (GitHub Actions annotates `.github`). */
    private suspend fun commitText(git: GitRunner, sha: String, path: String): String? {
        texts[sha to path]?.let { return it }
        val result = git.run(GitRunner.Command.CAT_FILE, listOf("blob", "$sha:$path"))
        if (!result.success) return null
        return result.output.joinToString("\n").also { texts[sha to path] = it }
    }

    private fun client(repo: RepoCoordinates) =
        GitHubRestClient(repo.server, token = { project.service<GitHubAuthService>().token(repo.server) })

    private fun actionsApi(repo: RepoCoordinates) = ActionsApi(client(repo))

    private fun source(repo: RepoCoordinates): ChecksSource {
        val api = ChecksApi(client(repo))
        return object : ChecksSource {
            override suspend fun checkRuns(sha: String) = api.checkRuns(repo, sha)
            override suspend fun annotations(checkRunId: Long) = api.annotations(repo, checkRunId)
        }
    }

    companion object {
        private val POLL_INTERVAL = 30.seconds
        private val RERUN_DELAY = 3.seconds
    }
}
