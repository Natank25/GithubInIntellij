package io.github.natank25.issues.vcs

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import git4idea.repo.GitRepository
import git4idea.repo.GitRepositoryChangeListener
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.pullrequests.checkout.PullRequestBranchLinks
import io.github.natank25.repo.GitHubRepoContext
import io.github.natank25.settings.GitHubIssuesSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** The issue or, when [isPullRequest], the pull request the checked-out branch belongs to. */
data class CurrentIssue(val repo: RepoCoordinates, val number: Int, val branch: String, val isPullRequest: Boolean = false)

class IssueBranchesState : BaseState() {
    /** "repoKey|branch" to issue number, for branches created from or linked to issues; [IssueBranches.NO_ISSUE] when unlinked. */
    var links by map<String, Int>()
}

/**
 * Which issue a branch belongs to (a branch checked out for a pull request belongs to that pull request instead): remembered for branches created with "Create Branch for Issue", otherwise
 * read from the branch name with the configured pattern. [currentIssue] follows checkouts.
 */
@Service(Service.Level.PROJECT)
@State(name = "GHInPlaceIssueBranches", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class IssueBranches(private val project: Project, scope: CoroutineScope) :
    SimplePersistentStateComponent<IssueBranchesState>(IssueBranchesState()) {

    private val repoChanges = MutableStateFlow(0)

    val currentIssue: StateFlow<CurrentIssue?> =
        combine(project.service<GitHubRepoContext>().selected, repoChanges) { repo, _ -> repo?.let(::resolveCurrent) }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        project.messageBus.connect(scope).subscribe(GitRepository.GIT_REPO_CHANGE, GitRepositoryChangeListener {
            repoChanges.update { it + 1 }
        })
    }

    fun remember(repo: RepoCoordinates, branch: String, number: Int) {
        state.links[key(repo, branch)] = number
        repoChanges.update { it + 1 }
    }

    /**
     * Unlinks [branch] from its issue. Remembered as "no issue", so the branch name doesn't link it again. A link
     * made on GitHub when the branch was created stays there.
     */
    fun forget(repo: RepoCoordinates, branch: String) {
        state.links[key(repo, branch)] = NO_ISSUE
        repoChanges.update { it + 1 }
    }

    fun issueFor(repo: RepoCoordinates, branch: String): Int? =
        resolve(state.links[key(repo, branch)], service<GitHubIssuesSettings>().branchNamePattern, branch)

    private fun resolveCurrent(repo: RepoCoordinates): CurrentIssue? {
        val branch = project.service<GitHubRepoContext>().gitRepositoryFor(repo)?.currentBranchName ?: return null
        service<PullRequestBranchLinks>().pullRequestFor(repo, branch)?.let { return CurrentIssue(repo, it, branch, isPullRequest = true) }
        return issueFor(repo, branch)?.let { CurrentIssue(repo, it, branch) }
    }

    companion object {
        internal fun key(repo: RepoCoordinates, branch: String) = "${repo.toKey()}|$branch"

        /** Remembered for a branch unlinked from its issue. */
        internal const val NO_ISSUE = 0

        /** A remembered link (or unlink) wins over the branch name. */
        internal fun resolve(remembered: Int?, pattern: String, branch: String): Int? = when (remembered) {
            NO_ISSUE -> null
            null -> BranchNaming.issueNumber(pattern, branch)
            else -> remembered
        }
    }
}
