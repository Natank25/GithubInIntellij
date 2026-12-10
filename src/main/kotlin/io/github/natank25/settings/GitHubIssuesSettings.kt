package io.github.natank25.settings

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.natank25.issues.vcs.BranchNaming

/** IDE-wide preferences for issue branches and commits. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceIssueSettings", storages = [Storage("ghInPlace.xml")])
class GitHubIssuesSettings : SimplePersistentStateComponent<GitHubIssuesSettings.SettingsState>(SettingsState()) {
    class SettingsState : BaseState() {
        var branchNamePattern by string(BranchNaming.DEFAULT_PATTERN)
        var addClosesLine by property(true)
        var linkBranchOnGitHub by property(true)
    }

    val branchNamePattern: String
        get() = state.branchNamePattern?.takeIf { BranchNaming.patternProblem(it) == null } ?: BranchNaming.DEFAULT_PATTERN
}
