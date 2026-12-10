package io.github.natank25.api

import java.util.concurrent.ConcurrentHashMap

/**
 * Loads GraphQL documents from `src/main/resources/graphql/`. A line `#import "fragments/x.graphql"`
 * appends that file once, so fragments can be shared between queries.
 */
object GraphQLQueries {
    private const val ROOT = "/graphql/"
    private val IMPORT = Regex("""^#import\s+"([^"]+)"\s*$""", RegexOption.MULTILINE)
    private val cache = ConcurrentHashMap<String, String>()

    /** [name] is the path below `graphql/` without the extension, for example `issues/searchIssues`. */
    fun load(name: String): String = cache.computeIfAbsent(name) { resolve("$it.graphql") }

    private fun resolve(path: String): String {
        val seen = LinkedHashSet<String>()
        val main = read(path)
        val parts = mutableListOf(IMPORT.replace(main, ""))
        fun addImports(text: String) {
            for (match in IMPORT.findAll(text)) {
                val imported = match.groupValues[1]
                if (seen.add(imported)) {
                    val content = read(imported)
                    parts += IMPORT.replace(content, "")
                    addImports(content)
                }
            }
        }
        addImports(main)
        return parts.joinToString("\n").trim()
    }

    private fun read(path: String): String =
        GraphQLQueries::class.java.getResource(ROOT + path)?.readText()
            ?: error("GraphQL document not found: $ROOT$path")
}
