package io.github.natank25.search

import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.ComboBox
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.InplaceButton
import com.intellij.openapi.ui.popup.IconButton
import com.intellij.util.ui.components.BorderLayoutPanel
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Label
import io.github.natank25.ui.LabelChips
import io.github.natank25.ui.plainForSwing
import java.awt.Dimension
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JList

/**
 * One option of a filter drop-down. [text] is shown in the list; the closed combo shows "prefix: text", or only
 * the prefix while the default is selected.
 */
data class FilterChoice<T>(val text: String, val value: T, val icon: Icon? = null)

/**
 * A filter drop-down. [fill] replaces its choices without calling the [onSelect] listener. Add [component] to the
 * UI, not the combo itself: it adds a cross that sets the filter back to [default], shown only while it is not.
 */
class FilterCombo<T>(private val prefix: String, private val default: T) : ComboBox<FilterChoice<T>>() {
    private var filling = false

    private val clearButton = InplaceButton(
        IconButton(MyMessageBundle.message("filter.clear", prefix), AllIcons.Actions.Close, AllIcons.Actions.CloseHovered),
    ) { clear() }

    /** The combo with its clear button. */
    val component: JComponent = BorderLayoutPanel().apply {
        isOpaque = false
        addToCenter(this@FilterCombo)
        addToRight(clearButton.apply { border = JBUI.Borders.emptyLeft(2) })
    }

    /** Whether the clear button shows, i.e. the selection is not the default. */
    internal val isClearable: Boolean get() = clearButton.isVisible

    /** Selects the default choice, as if the user had picked it. */
    fun clear() {
        (0 until itemCount).map(::getItemAt).firstOrNull { it.value == default }?.let { selectedItem = it }
    }

    /** What the closed combo shows. */
    internal fun closedText(choice: FilterChoice<T>): String = if (choice.value == default) prefix else "$prefix: ${choice.text}"

    /** As wide as the shown choice (not the widest one in the list), up to [MAX_WIDTH]. */
    override fun getPreferredSize(): Dimension =
        super.getPreferredSize().apply { width = width.coerceAtMost(JBUI.scale(MAX_WIDTH)) }

    init {
        addActionListener { updateClearButton() }
        updateClearButton()
        isSwingPopup = false
        // The setter: in a JComboBox subclass, Kotlin writes `renderer = ...` straight to the protected field.
        setRenderer(object : ColoredListCellRenderer<FilterChoice<T>>() {
            override fun customizeCellRenderer(list: JList<out FilterChoice<T>>, value: FilterChoice<T>?, index: Int, selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = value.icon
                append(plainForSwing(if (index == -1) closedText(value) else value.text))
            }
        })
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
        updateClearButton()
    }

    /** After a selection change: size the combo to the new choice and show the cross unless it is the default. */
    private fun updateClearButton() {
        @Suppress("UNCHECKED_CAST")
        val choice = selectedItem as? FilterChoice<T>
        // Swing sizes a combo to its prototype when it has one, instead of to its widest item.
        if (prototypeDisplayValue != choice) prototypeDisplayValue = choice
        clearButton.isVisible = choice != null && choice.value != default
        component.parent?.let { it.revalidate(); it.repaint() }
    }

    private companion object {
        const val MAX_WIDTH = 180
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
