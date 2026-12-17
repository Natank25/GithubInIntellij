package io.github.natank25.issues.list

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import io.github.natank25.api.GitHubJson
import io.github.natank25.search.MilestoneFilter
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchSort
import kotlinx.serialization.Serializable

/** A named issue list filter. */
data class SavedFilter(val name: String, val filter: IssueFilter)

/**
 * The saved filters, in the order they were saved, and the one the issue list starts with ([startName]; null: open
 * issues). Names are unique, ignoring case and surrounding spaces. No Swing, no platform.
 */
data class SavedFilters(val filters: List<SavedFilter> = emptyList(), val startName: String? = null) {
    fun named(name: String): SavedFilter? = filters.firstOrNull { same(it.name, name) }

    /** The saved filter equal to [filter], to show which one is applied. */
    fun matching(filter: IssueFilter): SavedFilter? = filters.firstOrNull { it.filter == filter }

    /** Saves [filter] as [name], in place of a filter of that name if there is one. */
    fun save(name: String, filter: IssueFilter): SavedFilters {
        val clean = name.trim()
        if (clean.isEmpty()) return this
        val index = filters.indexOfFirst { same(it.name, clean) }
        val saved = SavedFilter(clean, filter)
        return copy(filters = if (index >= 0) filters.toMutableList().apply { set(index, saved) } else filters + saved,
            startName = if (startName != null && same(startName, clean)) clean else startName)
    }

    fun delete(name: String): SavedFilters =
        copy(filters = filters.filterNot { same(it.name, name) }, startName = startName?.takeUnless { same(it, name) })

    /** Renames [from] to [to]; nothing when [to] is blank or another filter's name. */
    fun rename(from: String, to: String): SavedFilters {
        val clean = to.trim()
        if (clean.isEmpty() || filters.any { same(it.name, clean) && !same(it.name, from) }) return this
        return copy(filters = filters.map { if (same(it.name, from)) it.copy(name = clean) else it },
            startName = if (startName != null && same(startName, from)) clean else startName)
    }

    /** Starts the list with [name] (null: open issues). */
    fun startWith(name: String?): SavedFilters = copy(startName = name?.let { named(it)?.name })

    /** The filter the issue list starts with. */
    val start: IssueFilter get() = startName?.let(::named)?.filter ?: IssueFilter()

    private fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)
}

/** [SavedFilter] as stored: one JSON object per filter, people and milestones as text. */
internal object SavedFilterCodec {
    @Serializable
    private data class Stored(
        val name: String,
        val state: String = StateFilter.OPEN.name,
        val author: String = "any",
        val assignee: String = "any",
        val labels: List<String> = emptyList(),
        val milestone: String = "any",
        val sort: String = SearchSort.NEWEST.name,
        val text: String = "",
    )

    fun encode(saved: SavedFilter): String = GitHubJson.encodeToString(Stored.serializer(), saved.filter.let {
        Stored(saved.name, it.state.name, person(it.author), person(it.assignee), it.labels, milestone(it.milestone), it.sort.name, it.text)
    })

    /** Null for text that isn't a stored filter. */
    fun decode(text: String): SavedFilter? = runCatching { GitHubJson.decodeFromString(Stored.serializer(), text) }.getOrNull()?.let {
        SavedFilter(it.name, IssueFilter(
            state = StateFilter.entries.firstOrNull { s -> s.name == it.state } ?: StateFilter.OPEN,
            author = person(it.author),
            assignee = person(it.assignee),
            labels = it.labels,
            milestone = milestone(it.milestone),
            sort = SearchSort.entries.firstOrNull { s -> s.name == it.sort } ?: SearchSort.NEWEST,
            text = it.text,
        ))
    }

    private fun person(filter: PersonFilter): String = when (filter) {
        PersonFilter.Any -> "any"
        PersonFilter.Me -> "me"
        PersonFilter.Nobody -> "none"
        is PersonFilter.User -> "user:${filter.login}"
    }

    private fun person(text: String): PersonFilter = when {
        text == "me" -> PersonFilter.Me
        text == "none" -> PersonFilter.Nobody
        text.startsWith("user:") -> PersonFilter.User(text.removePrefix("user:"))
        else -> PersonFilter.Any
    }

    private fun milestone(filter: MilestoneFilter): String = when (filter) {
        MilestoneFilter.Any -> "any"
        MilestoneFilter.None -> "none"
        is MilestoneFilter.Titled -> "title:${filter.title}"
    }

    private fun milestone(text: String): MilestoneFilter = when {
        text == "none" -> MilestoneFilter.None
        text.startsWith("title:") -> MilestoneFilter.Titled(text.removePrefix("title:"))
        else -> MilestoneFilter.Any
    }
}

/** The saved issue filters, IDE-wide, so every project's issue list has them. */
@Service(Service.Level.APP)
@State(name = "GHInPlaceSavedIssueFilters", storages = [Storage("ghInPlace.xml")])
class SavedFiltersService : SimplePersistentStateComponent<SavedFiltersService.StoredState>(StoredState()) {
    class StoredState : BaseState() {
        var filters by list<String>()
        var startName by string()
    }

    var saved: SavedFilters
        get() = SavedFilters(state.filters.mapNotNull(SavedFilterCodec::decode), state.startName)
        set(value) {
            state.filters = value.filters.map(SavedFilterCodec::encode).toMutableList()
            state.startName = value.startName
        }

    fun update(change: (SavedFilters) -> SavedFilters) {
        saved = change(saved)
    }
}
