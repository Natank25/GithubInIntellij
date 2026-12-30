package io.github.natank25.actions.graphs

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

/**
 * A job as the workflow file declares it: its [id] (the key under `jobs:`), its `name:` (may hold `${{ }}`
 * expressions), the ids it [needs], whether it has a `strategy.matrix`, and the reusable workflow it [uses].
 */
data class FileJob(val id: String, val name: String?, val needs: List<String>, val matrix: Boolean, val uses: String?)

/** Reads a workflow file's `jobs:`, in the file's order. No Swing. */
object WorkflowJobs {
    /** The file's jobs, or null when it isn't YAML or has no `jobs:` map. */
    fun parse(yamlText: String): List<FileJob>? {
        val root = try {
            Yaml(SafeConstructor(LoaderOptions())).load<Any?>(yamlText) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return null
        val jobs = root["jobs"] as? Map<*, *> ?: return null
        return jobs.mapNotNull { (key, value) ->
            val id = key?.toString() ?: return@mapNotNull null
            val spec = value as? Map<*, *> ?: emptyMap<Any, Any>()
            val needs = when (val n = spec["needs"]) {
                is String -> listOf(n)
                is List<*> -> n.mapNotNull { it?.toString() }
                else -> emptyList()
            }
            FileJob(
                id = id,
                name = spec["name"]?.toString()?.takeIf { it.isNotBlank() },
                needs = needs,
                matrix = (spec["strategy"] as? Map<*, *>)?.get("matrix") != null,
                uses = spec["uses"]?.toString(),
            )
        }
    }

    /** Whether [path] (a run's) is a workflow file of the repository that can be read; an `@ref` suffix is dropped. */
    fun readablePath(path: String): String? = path.substringBefore('@').takeIf { it.startsWith(".github/workflows/") && it.length > 18 }
}
