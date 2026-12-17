package io.github.natank25.actions

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/** One `workflow_dispatch` input, as the workflow file declares it. */
data class WorkflowInput(
    val name: String,
    val description: String?,
    val required: Boolean,
    val default: String?,
    val type: Type,
    /** The choices of a [Type.CHOICE] input. */
    val options: List<String>,
) {
    enum class Type { STRING, BOOLEAN, CHOICE, NUMBER, ENVIRONMENT }
}

/** Reads a workflow file's `on.workflow_dispatch.inputs` and checks the values for them. No Swing. */
object WorkflowInputs {
    /**
     * The inputs of a workflow that can be run by hand (empty when it takes none), or null when it has no
     * `workflow_dispatch` trigger or the file can't be read.
     */
    fun parse(yamlText: String): List<WorkflowInput>? {
        val root = try {
            Yaml(SafeConstructor(LoaderOptions())).load<Any?>(yamlText) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return null
        // YAML 1.1 reads the key `on` as the boolean true.
        val on = root["on"] ?: root[true] ?: return null
        val dispatch = when (on) {
            is String -> return if (on == "workflow_dispatch") emptyList() else null
            is List<*> -> return if ("workflow_dispatch" in on) emptyList() else null
            is Map<*, *> -> if (on.containsKey("workflow_dispatch")) on["workflow_dispatch"] else return null
            else -> return null
        }
        val inputs = (dispatch as? Map<*, *>)?.get("inputs") as? Map<*, *> ?: return emptyList()
        return inputs.mapNotNull { (key, value) ->
            val name = key?.toString() ?: return@mapNotNull null
            val spec = value as? Map<*, *> ?: emptyMap<Any, Any>()
            val type = when (spec["type"]?.toString()) {
                "boolean" -> WorkflowInput.Type.BOOLEAN
                "choice" -> WorkflowInput.Type.CHOICE
                "number" -> WorkflowInput.Type.NUMBER
                "environment" -> WorkflowInput.Type.ENVIRONMENT
                else -> WorkflowInput.Type.STRING
            }
            WorkflowInput(
                name = name,
                description = spec["description"]?.toString()?.takeIf { it.isNotBlank() },
                required = spec["required"] == true || spec["required"]?.toString() == "true",
                default = spec["default"]?.toString(),
                type = type,
                options = (spec["options"] as? List<*>).orEmpty().mapNotNull { it?.toString() },
            )
        }
    }

    /** The names of required inputs left empty, and of number inputs that aren't numbers. */
    fun invalid(inputs: List<WorkflowInput>, values: Map<String, String>): List<String> = inputs.filter { input ->
        val value = values[input.name].orEmpty().trim()
        (input.required && value.isEmpty() && input.type != WorkflowInput.Type.BOOLEAN) ||
            (input.type == WorkflowInput.Type.NUMBER && value.isNotEmpty() && value.toDoubleOrNull() == null)
    }.map { it.name }

    /** The values to send: what was typed, without empty optional ones (GitHub then uses the defaults). */
    fun toSend(inputs: List<WorkflowInput>, values: Map<String, String>): Map<String, String> =
        inputs.mapNotNull { input -> values[input.name]?.trim()?.takeIf { it.isNotEmpty() }?.let { input.name to it } }.toMap()
}
