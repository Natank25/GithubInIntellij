package io.github.natank25.pullrequests

import com.intellij.util.messages.Topic
import io.github.natank25.api.RepoCoordinates

/** Published on the project message bus after the plugin changes a pull request, so open views can refresh. */
fun interface PullRequestsChangedListener {
    /** [number] is null when several pull requests changed. */
    fun pullRequestsChanged(repo: RepoCoordinates, number: Int?)

    companion object {
        @Topic.ProjectLevel
        val TOPIC: Topic<PullRequestsChangedListener> =
            Topic.create("GitHub pull requests changed", PullRequestsChangedListener::class.java)
    }
}
