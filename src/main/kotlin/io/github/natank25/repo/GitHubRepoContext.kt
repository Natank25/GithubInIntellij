package io.github.natank25.repo

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import git4idea.repo.GitRemote
import git4idea.repo.GitRepository
import org.jetbrains.plugins.github.api.GHRepositoryCoordinates
import org.jetbrains.plugins.github.api.GithubServerPath
import org.jetbrains.plugins.github.util.GHGitRepositoryMapping
import org.jetbrains.plugins.github.util.GHHostedRepositoriesManager

class RepoSelectionState : BaseState() {
    /** [RepoCoordinates.toKey] of the repository the user picked, when the project has several. */
    var selectedRepo by string()
}

/**
 * The GitHub repositories of the project's git remotes, as detected by the IDE's GitHub plugin, and the one
 * the issues UI works on. The choice is saved in the workspace file.
 */
@Service(Service.Level.PROJECT)
@State(name = "GitHubIssuesRepoSelection", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class GitHubRepoContext(project: Project, scope: CoroutineScope) :
    SimplePersistentStateComponent<RepoSelectionState>(RepoSelectionState()) {

    private val selectedKey = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class) // knownRepositoriesState is marked experimental by the GitHub plugin.
    private val mappings: StateFlow<Set<GHGitRepositoryMapping>> = project.service<GHHostedRepositoriesManager>().knownRepositoriesState

    /** Every GitHub repository among the project's remotes, sorted by name. */
    val repositories: StateFlow<List<RepoCoordinates>> =
        mappings.map(::toCoordinates).stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The local git repository whose remote is [repo], if any. */
    fun gitRepositoryFor(repo: RepoCoordinates): GitRepository? =
        mappings.value.firstOrNull { it.repository.toRepoCoordinates() == repo }?.gitRepository

    /** The local git repository and the remote that point at [repo], if any. */
    fun gitRemoteFor(repo: RepoCoordinates): Pair<GitRepository, GitRemote>? =
        mappings.value.firstOrNull { it.repository.toRepoCoordinates() == repo }?.let { it.gitRepository to it.gitRemote }

    /** The GitHub repository [remote] of [repository] points at, if it is one. */
    fun repositoryForRemote(repository: GitRepository, remote: GitRemote): RepoCoordinates? =
        mappings.value.firstOrNull { it.gitRepository == repository && it.gitRemote == remote }?.repository?.toRepoCoordinates()

    /** The repository to show; null when the project has no GitHub remote. */
    val selected: StateFlow<RepoCoordinates?> =
        combine(repositories, selectedKey, ::pickRepository)
            .stateIn(scope, SharingStarted.Eagerly, null)

    fun select(repo: RepoCoordinates) {
        state.selectedRepo = repo.toKey()
        selectedKey.value = repo.toKey()
    }

    override fun loadState(state: RepoSelectionState) {
        super.loadState(state)
        selectedKey.value = state.selectedRepo
    }

    companion object {
        /** The saved choice if it is still a remote, otherwise the first repository. */
        internal fun pickRepository(repositories: List<RepoCoordinates>, savedKey: String?): RepoCoordinates? =
            repositories.firstOrNull { it.toKey() == savedKey } ?: repositories.firstOrNull()

        private fun toCoordinates(mappings: Set<GHGitRepositoryMapping>): List<RepoCoordinates> =
            mappings.map { it.repository.toRepoCoordinates() }.distinct().sortedBy { it.fullName.lowercase() }

        internal fun GHRepositoryCoordinates.toRepoCoordinates(): RepoCoordinates =
            RepoCoordinates(serverPath.toGitHubServer(), repositoryPath.owner, repositoryPath.repository)

        internal fun GithubServerPath.toGitHubServer(): GitHubServer =
            GitHubServer(host = host, webUrl = toUrl(), graphQLUrl = toGraphQLUrl())
    }
}
