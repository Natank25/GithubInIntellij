package io.github.natank25.projects.board

import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.ColorIcon
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.FieldValue
import io.github.natank25.api.model.ProjectField
import io.github.natank25.api.model.ProjectItem
import io.github.natank25.api.model.ProjectIteration
import io.github.natank25.api.model.ProjectOption
import io.github.natank25.ui.ChooserPopups
import io.github.natank25.ui.DateFormats
import io.github.natank25.ui.plainForSwing
import javax.swing.JComponent

/**
 * The editors for an item's value in one of the project's own fields, as popups (the table and the board's details
 * panel use the same ones): a text field for text, numbers and dates (Enter saves, an empty value clears), a list
 * for an option or an iteration, checkboxes for a multi-select field. [onChange] gets the new value (null: cleared),
 * and is only called when it differs from the item's.
 */
object FieldEditorPopups {
    fun edit(item: ProjectItem, field: ProjectField, owner: JComponent, at: RelativePoint?, onChange: (FieldValue?) -> Unit) {
        val current = item.values[field.id]
        fun change(value: FieldValue?) {
            if (value != current) onChange(value)
        }
        when (field) {
            is ProjectField.Text, is ProjectField.Number, is ProjectField.Date -> typed(item, field, owner, at, ::change)
            is ProjectField.SingleSelect -> {
                val choices = listOf<Choice<ProjectOption>>(Choice(null)) + field.options.map { Choice(it) }
                ChooserPopups.singleSelect(owner, plainForSwing(field.name), choices,
                    { plainForSwing(it.value?.name ?: MyMessageBundle.message("board.edit.none")) },
                    { choice -> choice.value?.let { ColorIcon(JBUI.scale(10), it.color.toColor()) } }, at) { choice ->
                    change(choice.value?.let { FieldValue.SingleSelect(it.id) })
                }
            }
            is ProjectField.Iteration -> {
                val choices = listOf<Choice<ProjectIteration>>(Choice(null)) + FieldEditing.iterationChoices(field).map { Choice(it) }
                ChooserPopups.singleSelect(owner, plainForSwing(field.name), choices, { choice ->
                    choice.value?.let { plainForSwing(MyMessageBundle.message("board.edit.iteration", it.title, DateFormats.texts.date(it.startDate),
                        DateFormats.texts.date(it.endDate.minusDays(1)))) } ?: MyMessageBundle.message("board.edit.none")
                }, at = at) { choice ->
                    change(choice.value?.let(FieldEditing::value))
                }
            }
            is ProjectField.MultiSelect -> {
                val selected = (current as? FieldValue.MultiSelect)?.optionIds.orEmpty().toSet()
                ChooserPopups.multiSelect(owner, plainForSwing(field.name), field.options, field.options.filter { it.id in selected }.toSet(),
                    { plainForSwing(it.name) }, at) { chosen ->
                    change(FieldEditing.multiSelect(field, chosen.map { it.id }.toSet()))
                }
            }
            is ProjectField.BuiltIn -> Unit
        }
    }

    /** "None" first in a list of choices; the popups need non-null items. */
    private data class Choice<T>(val value: T?)

    private fun typed(item: ProjectItem, field: ProjectField, owner: JComponent, at: RelativePoint?, change: (FieldValue?) -> Unit) {
        val input = JBTextField(FieldEditing.editText(item, field), 28).apply {
            emptyText.text = when (field) {
                is ProjectField.Number -> MyMessageBundle.message("board.edit.number.hint")
                is ProjectField.Date -> MyMessageBundle.message("board.edit.date.hint")
                else -> MyMessageBundle.message("board.edit.text.hint")
            }
        }
        val error = JBLabel().apply {
            foreground = NamedColorUtil.getErrorForeground()
            isVisible = false
        }
        val panel = BorderLayoutPanel().apply {
            border = JBUI.Borders.empty(6)
            addToCenter(input)
            addToBottom(error)
        }
        lateinit var popup: JBPopup
        input.addActionListener {
            when (val parsed = FieldEditing.parse(field, input.text)) {
                is FieldEditing.Parsed.Value -> {
                    popup.closeOk(null)
                    change(parsed.value)
                }
                FieldEditing.Parsed.Invalid.NUMBER, FieldEditing.Parsed.Invalid.DATE -> {
                    input.putClientProperty("JComponent.outline", "error")
                    error.text = MyMessageBundle.message(if (parsed == FieldEditing.Parsed.Invalid.NUMBER) "board.edit.number.invalid" else "board.edit.date.invalid")
                    error.isVisible = true
                    popup.pack(true, true)
                }
            }
        }
        popup = JBPopupFactory.getInstance().createComponentPopupBuilder(panel, input)
            .setTitle(plainForSwing(field.name))
            .setAdText(MyMessageBundle.message("board.edit.typed.ad"))
            .setRequestFocus(true)
            .setFocusable(true)
            .setCancelOnClickOutside(true)
            .setMovable(true)
            .createPopup()
        if (at != null) popup.show(at) else popup.showUnderneathOf(owner)
    }
}
