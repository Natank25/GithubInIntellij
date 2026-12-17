package io.github.natank25.pullrequests.checkout

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.settings.GitHubIssuesSettings

class PullRequestBranchLinksState : BaseState() {
    /** "repoKey|branch" to pull request number, for branches made by "Check Out" or "Open in Worktree". */
    var links by map<String, Int>()
}

/**
 * Which pull request a local branch was checked out for. IDE-wide rather than per project, so the window "Open in
 * Worktree" opens knows it too. Branches named with the fork pattern (`pr/N`) are recognized without a link.
 */
@Service(Service.Level.APP)
@State(name = "GHInPlacePullRequestBranches", storages = [Storage(StoragePathMacros.NON_ROAMABLE_FILE)])
class PullRequestBranchLinks : SimplePersistentStateComponent<PullRequestBranchLinksState>(PullRequestBranchLinksState()) {
    fun remember(repo: RepoCoordinates, branch: String, number: Int) {
        state.links[key(repo, branch)] = number
    }

    fun pullRequestFor(repo: RepoCoordinates, branch: String): Int? =
        state.links[key(repo, branch)] ?: CheckoutPlans.numberFromBranch(branch, service<GitHubIssuesSettings>().pullRequestBranchPattern)

    private fun key(repo: RepoCoordinates, branch: String) = "${repo.toKey()}|$branch"
}
