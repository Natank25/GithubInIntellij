package io.github.natank25.issues.list

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.WrapLayout
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.search.FilterChoice
import io.github.natank25.search.FilterChoices
import io.github.natank25.search.FilterCombo
import io.github.natank25.search.MilestoneFilter
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchSort
import java.awt.FlowLayout
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

/**
 * Search field plus state, author, assignee, label, milestone and sort drop-downs. Calls [onChange] with the
 * new filter on every user edit; [setFilter] updates the controls without calling it.
 */
class IssueFilterBar : BorderLayoutPanel() {
    var onChange: (IssueFilter) -> Unit = {}

    private var filter = IssueFilter()
    private var updating = false

    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = MyMessageBundle.message("issue.filter.search.placeholder")
    }
    private val defaults = IssueFilter()
    internal val state = FilterCombo(MyMessageBundle.message("filter.state"), defaults.state)
    internal val author = FilterCombo(MyMessageBundle.message("filter.author"), defaults.author)
    internal val assignee = FilterCombo(MyMessageBundle.message("filter.assignee"), defaults.assignee)
    internal val label = FilterCombo(MyMessageBundle.message("filter.label"), defaults.labels.firstOrNull())
    internal val milestone = FilterCombo(MyMessageBundle.message("issue.filter.milestone"), defaults.milestone)
    internal val sort = FilterCombo(MyMessageBundle.message("filter.sort"), defaults.sort)

    private var users: List<Actor> = emptyList()
    private var labels: List<Label> = emptyList()
    private var milestones: List<Milestone> = emptyList()

    init {
        border = JBUI.Borders.empty(4, 6)
        addToTop(search)
        addToCenter(JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(4))).apply {
            border = JBUI.Borders.emptyTop(2)
            listOf(state, author, assignee, label, milestone, sort).forEach { add(it.component) }
        })
        rebuildChoices()

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = edit { it.copy(text = search.text) }
        })
        state.onSelect { v -> edit { it.copy(state = v) } }
        author.onSelect { v -> edit { it.copy(author = v) } }
        assignee.onSelect { v -> edit { it.copy(assignee = v) } }
        label.onSelect { v -> edit { it.copy(labels = listOfNotNull(v)) } }
        milestone.onSelect { v -> edit { it.copy(milestone = v) } }
        sort.onSelect { v -> edit { it.copy(sort = v) } }
    }

    fun setFilter(newFilter: IssueFilter) {
        filter = newFilter
        rebuildChoices()
    }

    /** Fills the drop-downs with the repository's users, labels and milestones. */
    fun setMetadata(users: List<Actor>, labels: List<Label>, milestones: List<Milestone>) {
        this.users = users
        this.labels = labels
        this.milestones = milestones
        rebuildChoices()
    }

    private fun edit(transform: (IssueFilter) -> IssueFilter) {
        if (updating) return
        val next = transform(filter)
        if (next == filter) return
        filter = next
        // Users can pick a user, label or milestone that the metadata does not list (typed into the search
        // field elsewhere); rebuilding keeps the selection visible.
        rebuildChoices()
        onChange(next)
    }

    private fun rebuildChoices() {
        updating = true
        try {
            if (search.text != filter.text) search.text = filter.text
            state.fill(filter.state, StateFilter.entries.map { FilterChoice(stateText(it), it) })
            author.fill(filter.author, FilterChoices.people(users, includeNobody = false, current = filter.author))
            assignee.fill(filter.assignee, FilterChoices.people(users, includeNobody = true, current = filter.assignee))
            label.fill(filter.labels.firstOrNull(), FilterChoices.labels(labels, filter.labels.firstOrNull()))
            milestone.fill(filter.milestone, milestoneChoices(filter.milestone))
            sort.fill(filter.sort, FilterChoices.sorts())
        } finally {
            updating = false
        }
    }

    private fun milestoneChoices(current: MilestoneFilter): List<FilterChoice<MilestoneFilter>> = buildList {
        add(FilterChoice(FilterChoices.anyText(), MilestoneFilter.Any))
        add(FilterChoice(MyMessageBundle.message("issue.filter.no.milestone"), MilestoneFilter.None))
        val titles = milestones.map { it.title }.toMutableList()
        if (current is MilestoneFilter.Titled && current.title !in titles) titles.add(0, current.title)
        titles.forEach { add(FilterChoice(it, MilestoneFilter.Titled(it))) }
    }

    private fun stateText(state: StateFilter) = when (state) {
        StateFilter.OPEN -> MyMessageBundle.message("filter.state.open")
        StateFilter.CLOSED -> MyMessageBundle.message("filter.state.closed")
        StateFilter.ALL -> MyMessageBundle.message("filter.state.all")
    }
}
