package io.github.natank25.actions

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Workflow
import io.github.natank25.ui.plainForSwing
import javax.swing.JComponent

/**
 * "Run Workflow": the branch to run on and a field for each of the workflow's `workflow_dispatch` inputs (text,
 * checkbox, or drop-down for choices), pre-filled with their defaults. [inputs] are those of the file on [ref].
 */
class RunWorkflowDialog(
    project: Project,
    private val workflow: Workflow,
    branches: List<String>,
    ref: String,
    private val inputs: List<WorkflowInput>,
) : DialogWrapper(project) {
    private val branchBox = ComboBox((listOf(ref) + branches.filter { it != ref }).toTypedArray()).apply { isEditable = true }
    private val fields = LinkedHashMap<String, () -> String>()
    private val components = HashMap<String, JComponent>()

    init {
        title = MyMessageBundle.message("actions.run.title", plainForSwing(workflow.name))
        setOKButtonText(MyMessageBundle.message("actions.run.ok"))
        init()
    }

    val branch: String get() = (branchBox.editor.item ?: branchBox.selectedItem)?.toString()?.trim().orEmpty()

    /** What was entered, by input name ("true"/"false" for checkboxes). */
    val values: Map<String, String> get() = fields.mapValues { it.value() }

    override fun createCenterPanel(): JComponent = panel {
        row(MyMessageBundle.message("actions.run.branch")) { cell(branchBox).align(AlignX.FILL) }
            .rowComment(MyMessageBundle.message("actions.run.branch.comment", ref()))
        if (inputs.isEmpty()) row { comment(MyMessageBundle.message("actions.run.no.inputs")) }
        for (input in inputs) {
            val label = plainForSwing(input.name) + if (input.required) " *" else ""
            when (input.type) {
                WorkflowInput.Type.BOOLEAN -> row {
                    val box = JBCheckBox(label, input.default == "true")
                    fields[input.name] = { box.isSelected.toString() }
                    components[input.name] = box
                    cell(box).apply { input.description?.let { comment(plainForSwing(it)) } }
                }
                WorkflowInput.Type.CHOICE -> row("$label:") {
                    val combo = ComboBox(input.options.toTypedArray()).apply { input.default?.let { selectedItem = it } }
                    fields[input.name] = { combo.selectedItem?.toString().orEmpty() }
                    components[input.name] = combo
                    cell(combo).apply { input.description?.let { comment(plainForSwing(it)) } }
                }
                else -> row("$label:") {
                    val field = JBTextField(input.default.orEmpty())
                    fields[input.name] = { field.text }
                    components[input.name] = field
                    cell(field).align(AlignX.FILL).apply { input.description?.let { comment(plainForSwing(it)) } }
                }
            }
        }
    }

    private fun ref() = branchBox.selectedItem?.toString().orEmpty()

    override fun doValidate(): ValidationInfo? {
        if (branch.isEmpty()) return ValidationInfo(MyMessageBundle.message("actions.run.branch.empty"), branchBox)
        val invalid = WorkflowInputs.invalid(inputs, values).firstOrNull() ?: return null
        val input = inputs.first { it.name == invalid }
        val key = if (input.type == WorkflowInput.Type.NUMBER && values[invalid].orEmpty().isNotBlank()) "actions.run.not.number" else "actions.run.required"
        return ValidationInfo(MyMessageBundle.message(key, plainForSwing(invalid)), components[invalid])
    }
}
