package io.github.natank25.search

import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Label
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.plainForSwing
import javax.swing.Icon
import javax.swing.JList

/** One option of a filter drop-down. [text] is shown in the list; the closed combo shows "prefix: text". */
data class FilterChoice<T>(val text: String, val value: T, val icon: Icon? = null)

/** A filter drop-down. [fill] replaces its choices without calling the [onSelect] listener. */
class FilterCombo<T>(prefix: String) : ComboBox<FilterChoice<T>>() {
    private var filling = false

    init {
        isSwingPopup = false
        renderer = object : ColoredListCellRenderer<FilterChoice<T>>() {
            override fun customizeCellRenderer(list: JList<out FilterChoice<T>>, value: FilterChoice<T>?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = value.icon
                append(plainForSwing(if (index == -1) "$prefix: ${value.text}" else value.text))
            }
        }
    }

    fun fill(selected: T, choices: List<FilterChoice<T>>) {
        filling = true
        try {
            removeAllItems()
            choices.forEach(::addItem)
            selectedItem = choices.firstOrNull { it.value == selected } ?: choices.firstOrNull()
        } finally {
            filling = false
        }
    }

    fun onSelect(action: (T) -> Unit) = addActionListener {
        if (filling) return@addActionListener
        @Suppress("UNCHECKED_CAST")
        (selectedItem as? FilterChoice<T>)?.let { action(it.value) }
    }
}

/** Choice lists shared by the issue and pull request filter bars. */
object FilterChoices {
    fun anyText(): String = MyMessageBundle.message("filter.any")

    /** Any, Me, (Nobody,) then the repository's users; keeps [current] listed even if it is not one of them. */
    fun people(users: List<Actor>, includeNobody: Boolean, current: PersonFilter): List<FilterChoice<PersonFilter>> = buildList {
        add(FilterChoice(anyText(), PersonFilter.Any))
        add(FilterChoice(MyMessageBundle.message("filter.me"), PersonFilter.Me))
        if (includeNobody) add(FilterChoice(MyMessageBundle.message("filter.nobody"), PersonFilter.Nobody))
        val logins = users.map { it.login }.toMutableList()
        if (current is PersonFilter.User && current.login !in logins) logins.add(0, current.login)
        logins.forEach { add(FilterChoice(it, PersonFilter.User(it))) }
    }

    /** Any, then the repository's labels with their colors; keeps [current] listed even if it is not one of them. */
    fun labels(labels: List<Label>, current: String?): List<FilterChoice<String?>> = buildList {
        add(FilterChoice(anyText(), null))
        if (current != null && labels.none { it.name == current }) add(FilterChoice(current, current))
        labels.forEach { add(FilterChoice(it.name, it.name, LabelChips.parseColor(it.color)?.let { c -> ColorIcon(JBUI.scale(10), c) })) }
    }

    fun sorts(): List<FilterChoice<SearchSort>> = SearchSort.entries.map { sort ->
        FilterChoice(
            when (sort) {
                SearchSort.NEWEST -> MyMessageBundle.message("filter.sort.newest")
                SearchSort.OLDEST -> MyMessageBundle.message("filter.sort.oldest")
                SearchSort.RECENTLY_UPDATED -> MyMessageBundle.message("filter.sort.updated")
                SearchSort.MOST_COMMENTED -> MyMessageBundle.message("filter.sort.comments")
            },
            sort,
        )
    }
}
