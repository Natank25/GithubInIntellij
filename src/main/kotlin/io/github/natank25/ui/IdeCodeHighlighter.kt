package io.github.natank25.ui

import com.intellij.lang.Language
import com.intellij.markdown.utils.lang.HtmlSyntaxHighlighter
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.LanguageFileType

/**
 * Colors code blocks with the IDE's own highlighting and color scheme, like the Markdown preview and Quick
 * Documentation. The block's language is found by id ("kotlin", "JSON"), file extension ("kt", "js", "yml") or
 * name; unknown languages stay plain.
 */
object IdeCodeHighlighter : CodeHighlighter {
    override fun highlight(language: String?, code: String): String? {
        val found = language?.let(::find) ?: return null
        return HtmlSyntaxHighlighter.colorHtmlChunk(null, found, code).toString()
    }

    internal fun find(name: String): Language? {
        val wanted = name.trim().lowercase().ifEmpty { return null }
        val languages = Language.getRegisteredLanguages()
        languages.firstOrNull { it.id.lowercase() == wanted }?.let { return it }
        (FileTypeManager.getInstance().getFileTypeByExtension(wanted) as? LanguageFileType)?.language?.let { return it }
        return languages.firstOrNull { it.displayName.lowercase() == wanted }
    }
}
