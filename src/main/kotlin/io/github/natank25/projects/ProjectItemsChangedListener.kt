package io.github.natank25.projects

import com.intellij.util.messages.Topic

/** Published on the project message bus after an item was added to a GitHub Project from outside its tab. */
fun interface ProjectItemsChangedListener {
    fun itemsChanged(projectId: String)

    companion object {
        @Topic.ProjectLevel
        val TOPIC: Topic<ProjectItemsChangedListener> = Topic.create("GitHub project items changed", ProjectItemsChangedListener::class.java)
    }
}
