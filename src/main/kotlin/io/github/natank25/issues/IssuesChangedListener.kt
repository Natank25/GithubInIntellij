package io.github.natank25.issues

import com.intellij.util.messages.Topic
import io.github.natank25.api.RepoCoordinates

/** Published on the project message bus after the plugin changes an issue, so open views can refresh. */
fun interface IssuesChangedListener {
    /** [issueNumber] is null when several issues, or repository metadata such as labels, changed. */
    fun issuesChanged(repo: RepoCoordinates, issueNumber: Int?)

    companion object {
        @Topic.ProjectLevel
        val TOPIC: Topic<IssuesChangedListener> = Topic.create("GitHub issues changed", IssuesChangedListener::class.java)
    }
}
