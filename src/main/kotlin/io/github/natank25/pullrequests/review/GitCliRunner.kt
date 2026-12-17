package io.github.natank25.pullrequests.review

import com.intellij.openapi.project.Project
import git4idea.commands.Git
import git4idea.commands.GitCommand
import git4idea.commands.GitLineHandler
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Runs git through the IDE's Git integration, which supplies credentials for remote commands. */
class GitCliRunner(private val project: Project, private val repository: GitRepository, private val remote: GitRemote) : GitRunner {
    override suspend fun run(command: GitRunner.Command, args: List<String>, remote: Boolean): GitRunner.Result =
        withContext(Dispatchers.IO) {
            val handler = GitLineHandler(project, repository.root, command.toGit()).apply {
                setSilent(true)
                addParameters(args)
                if (remote) setUrls(this@GitCliRunner.remote.urls)
            }
            val result = Git.getInstance().runCommand(handler)
            GitRunner.Result(result.success(), result.output, result.errorOutputAsJoinedString)
        }

    private fun GitRunner.Command.toGit(): GitCommand = when (this) {
        GitRunner.Command.FETCH -> GitCommand.FETCH
        GitRunner.Command.CAT_FILE -> GitCommand.CAT_FILE
        GitRunner.Command.MERGE_BASE -> GitCommand.MERGE_BASE
        GitRunner.Command.MERGE -> GitCommand.MERGE
        GitRunner.Command.WORKTREE -> GitCommand.WORKTREE
        GitRunner.Command.VERSION -> GitCommand.VERSION
        GitRunner.Command.LOG -> GitCommand.LOG
        GitRunner.Command.REV_LIST -> GitCommand.REV_LIST
    }
}
