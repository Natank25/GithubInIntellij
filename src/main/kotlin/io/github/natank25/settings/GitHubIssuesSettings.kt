package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.natank25.issues.vcs.BranchNaming
import io.github.natank25.pullrequests.checkout.CheckoutPlans

/** IDE-wide preferences for issue and pull request branches and commits. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceIssueSettings", storages = [Storage("ghInPlace.xml")])
class GitHubIssuesSettings : SimplePersistentStateComponent<GitHubIssuesSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        var branchNamePattern by string(BranchNaming.DEFAULT_PATTERN)
        var addClosesLine by property(true)
        var linkBranchOnGitHub by property(true)
        var pullRequestBranchPattern by string(CheckoutPlans.DEFAULT_PATTERN)
    }

    /** The name of local branches for pull requests from forks; must contain `{number}`. */
    val pullRequestBranchPattern: String
        get() = CheckoutPlans.usable(state.pullRequestBranchPattern.orEmpty())

    val branchNamePattern: String
        get() = state.branchNamePattern?.takeIf(BranchNaming::isUsable) ?: BranchNaming.DEFAULT_PATTERN
}
