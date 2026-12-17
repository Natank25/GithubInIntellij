package io.github.natank25.issues.notes

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.natank25.api.RepoCoordinates

/**
 * The user's own notes on issues, in markdown, kept on this computer only (never sent to GitHub, not synced
 * with the IDE's settings). IDE-wide, so a worktree's window sees the same notes.
 */
@Service(Service.Level.APP)
@State(name = "GHInPlaceIssueNotes", storages = [Storage("ghInPlaceNotes.xml", roamingType = RoamingType.DISABLED)])
class IssueNotes : SimplePersistentStateComponent<IssueNotes.StoredState>(StoredState()) {
    class StoredState : BaseState() {
        /** "repoKey#number" to the notes. */
        var notes by map<String, String>()
    }

    fun get(repo: RepoCoordinates, number: Int): String = state.notes[key(repo, number)].orEmpty()

    /** Blank notes are removed. */
    fun set(repo: RepoCoordinates, number: Int, text: String) {
        // The state's map counts its own changes, so they are saved.
        val key = key(repo, number)
        if (text.isBlank()) state.notes.remove(key) else if (state.notes[key] != text) state.notes[key] = text
    }

    private fun key(repo: RepoCoordinates, number: Int) = "${repo.toKey()}#$number"
}
