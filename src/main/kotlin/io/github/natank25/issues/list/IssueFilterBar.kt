package io.github.natank25.issues.list

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.WrapLayout
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import io.github.natank25.ui.LabelChips
import java.awt.FlowLayout
import javax.swing.Icon
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

/** One option of a filter drop-down. [text] is shown in the list; the closed combo shows "prefix: text". */
private data class Choice<T>(val text: String, val value: T, val icon: Icon? = null)

/**
 * Search field plus state, author, assignee, label, milestone and sort drop-downs. Calls [onChange] with the
 * new filter on every user edit; [setFilter] updates the controls without calling it.
 */
class IssueFilterBar(private val onChange: (IssueFilter) -> Unit) : BorderLayoutPanel() {
    private var filter = IssueFilter()
    private var updating = false

    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = MyMessageBundle.message("issue.filter.search.placeholder")
    }
    private val state = combo(MyMessageBundle.message("issue.filter.state"))
    private val author = combo(MyMessageBundle.message("issue.filter.author"))
    private val assignee = combo(MyMessageBundle.message("issue.filter.assignee"))
    private val label = combo(MyMessageBundle.message("issue.filter.label"))
    private val milestone = combo(MyMessageBundle.message("issue.filter.milestone"))
    private val sort = combo(MyMessageBundle.message("issue.filter.sort"))

    private var users: List<Actor> = emptyList()
    private var labels: List<Label> = emptyList()
    private var milestones: List<Milestone> = emptyList()

    init {
        border = JBUI.Borders.empty(4, 6)
        addToTop(search)
        addToCenter(JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(4))).apply {
            border = JBUI.Borders.emptyTop(2)
            listOf(state, author, assignee, label, milestone, sort).forEach(::add)
        })
        rebuildChoices()

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = edit { it.copy(text = search.text) }
        })
        @Suppress("UNCHECKED_CAST")
        fun <T> onSelect(box: ComboBox<Choice<*>>, apply: (IssueFilter, T) -> IssueFilter) = box.addActionListener {
            val choice = box.selectedItem as? Choice<*> ?: return@addActionListener
            edit { apply(it, choice.value as T) }
        }
        onSelect<StateFilter>(state) { f, v -> f.copy(state = v) }
        onSelect<PersonFilter>(author) { f, v -> f.copy(author = v) }
        onSelect<PersonFilter>(assignee) { f, v -> f.copy(assignee = v) }
        onSelect<String?>(label) { f, v -> f.copy(labels = listOfNotNull(v)) }
        onSelect<MilestoneFilter>(milestone) { f, v -> f.copy(milestone = v) }
        onSelect<IssueSort>(sort) { f, v -> f.copy(sort = v) }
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
            fill(state, filter.state, StateFilter.entries.map { Choice(stateText(it), it) })
            fill(author, filter.author, personChoices(includeNobody = false, current = filter.author))
            fill(assignee, filter.assignee, personChoices(includeNobody = true, current = filter.assignee))
            fill(label, filter.labels.firstOrNull(), labelChoices(filter.labels.firstOrNull()))
            fill(milestone, filter.milestone, milestoneChoices(filter.milestone))
            fill(sort, filter.sort, IssueSort.entries.map { Choice(sortText(it), it) })
        } finally {
            updating = false
        }
    }

    private fun personChoices(includeNobody: Boolean, current: PersonFilter): List<Choice<PersonFilter>> = buildList {
        add(Choice(MyMessageBundle.message("issue.filter.any"), PersonFilter.Any))
        add(Choice(MyMessageBundle.message("issue.filter.me"), PersonFilter.Me))
        if (includeNobody) add(Choice(MyMessageBundle.message("issue.filter.nobody"), PersonFilter.Nobody))
        val logins = users.map { it.login }.toMutableList()
        if (current is PersonFilter.User && current.login !in logins) logins.add(0, current.login)
        logins.forEach { add(Choice(it, PersonFilter.User(it))) }
    }

    private fun labelChoices(current: String?): List<Choice<String?>> = buildList {
        add(Choice(MyMessageBundle.message("issue.filter.any"), null))
        val known = labels.map { it.name }
        if (current != null && current !in known) add(Choice(current, current))
        labels.forEach { add(Choice(it.name, it.name, LabelChips.parseColor(it.color)?.let { c -> ColorIcon(JBUI.scale(10), c) })) }
    }

    private fun milestoneChoices(current: MilestoneFilter): List<Choice<MilestoneFilter>> = buildList {
        add(Choice(MyMessageBundle.message("issue.filter.any"), MilestoneFilter.Any))
        add(Choice(MyMessageBundle.message("issue.filter.no.milestone"), MilestoneFilter.None))
        val titles = milestones.map { it.title }.toMutableList()
        if (current is MilestoneFilter.Titled && current.title !in titles) titles.add(0, current.title)
        titles.forEach { add(Choice(it, MilestoneFilter.Titled(it))) }
    }

    private fun <T> fill(box: ComboBox<Choice<*>>, selected: T, choices: List<Choice<T>>) {
        box.removeAllItems()
        choices.forEach { box.addItem(it) }
        box.selectedItem = choices.firstOrNull { it.value == selected } ?: choices.firstOrNull()
    }

    private fun combo(prefix: String): ComboBox<Choice<*>> = ComboBox<Choice<*>>().apply {
        isSwingPopup = false
        renderer = object : ColoredListCellRenderer<Choice<*>>() {
            override fun customizeCellRenderer(list: JList<out Choice<*>>, value: Choice<*>?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = value.icon
                append(if (index == -1) "$prefix: ${value.text}" else value.text)
            }
        }
    }

    private fun stateText(state: StateFilter) = when (state) {
        StateFilter.OPEN -> MyMessageBundle.message("issue.filter.state.open")
        StateFilter.CLOSED -> MyMessageBundle.message("issue.filter.state.closed")
        StateFilter.ALL -> MyMessageBundle.message("issue.filter.state.all")
    }

    private fun sortText(sort: IssueSort) = when (sort) {
        IssueSort.NEWEST -> MyMessageBundle.message("issue.filter.sort.newest")
        IssueSort.OLDEST -> MyMessageBundle.message("issue.filter.sort.oldest")
        IssueSort.RECENTLY_UPDATED -> MyMessageBundle.message("issue.filter.sort.updated")
        IssueSort.MOST_COMMENTED -> MyMessageBundle.message("issue.filter.sort.comments")
    }
}
