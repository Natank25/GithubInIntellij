package io.github.natank25.pullrequests.checkout

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.util.ExecUtil
import com.intellij.ide.RecentProjectsManager
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import git4idea.config.GitExecutableManager
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.auth.GitHubAuthService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/**
 * Deletes a pull request's review worktree once its review is submitted: closes its window, then
 * `git worktree remove` (never forced: uncommitted changes keep it) and forgets it in the recent projects.
 * App-level, since the work goes on after the worktree's project is closed.
 */
@Service(Service.Level.APP)
class WorktreeRemoval(private val scope: CoroutineScope) {
    /** The review worktree [project] is for pull request [number] of [repo], or null. */
    fun reviewWorktree(project: Project, repo: RepoCoordinates, number: Int): Path? {
        val dir = project.basePath?.let { Path.of(it) } ?: return null
        return dir.takeIf { Worktrees.isReviewWorktree(it, Path.of(PathManager.getSystemPath()), repo, number) }
    }

    fun closeAndRemove(project: Project, worktree: Path, number: Int) {
        scope.launch {
            val status = git(worktree, "status", "--porcelain")
            if (status == null || status.isNotBlank()) {
                return@launch notify(project, MyMessageBundle.message("pr.worktree.delete.kept", number),
                    MyMessageBundle.message(if (status == null) "pr.worktree.delete.no.status" else "pr.worktree.delete.dirty"), NotificationType.WARNING)
            }
            val main = git(worktree, "rev-parse", "--git-common-dir")?.let { Worktrees.mainWorkTree(worktree, it) }
                ?: return@launch notify(project, MyMessageBundle.message("pr.worktree.delete.kept", number),
                    MyMessageBundle.message("pr.worktree.delete.no.main"), NotificationType.WARNING)
            val closed = withContext(Dispatchers.EDT) { ProjectManager.getInstance().closeAndDispose(project) }
            if (!closed) return@launch
            val removed = run(main, "worktree", "remove", worktree.toString())
            if (removed.exitCode == 0) {
                RecentProjectsManager.getInstance().removePath(worktree.toString().replace('\\', '/'))
                notify(null, MyMessageBundle.message("pr.worktree.delete.done", number), worktree.toString(), NotificationType.INFORMATION)
            } else {
                notify(null, MyMessageBundle.message("pr.worktree.delete.failed", number), removed.stderr.trim().ifEmpty { worktree.toString() }, NotificationType.ERROR)
            }
        }
    }

    private class Result(val exitCode: Int, val stdout: String, val stderr: String)

    private suspend fun run(dir: Path, vararg args: String): Result = withContext(Dispatchers.IO) {
        try {
            val output = ExecUtil.execAndGetOutput(
                GeneralCommandLine(GitExecutableManager.getInstance().pathToGit, *args).withWorkingDirectory(dir))
            Result(output.exitCode, output.stdout, output.stderr)
        } catch (e: Exception) {
            Result(-1, "", e.message.orEmpty())
        }
    }

    /** stdout of a git command that succeeded, else null. */
    private suspend fun git(dir: Path, vararg args: String): String? = run(dir, *args).takeIf { it.exitCode == 0 }?.stdout

    private suspend fun notify(project: Project?, title: String, text: String, type: NotificationType) = withContext(Dispatchers.EDT) {
        NotificationGroupManager.getInstance().getNotificationGroup(GitHubAuthService.NOTIFICATION_GROUP)
            .createNotification(title, text, type).notify(project?.takeIf { !it.isDisposed })
    }
}
