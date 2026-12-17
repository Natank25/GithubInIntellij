package io.github.natank25.ui

import com.intellij.openapi.util.text.StringUtil
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.html.GeneratingProvider
import org.intellij.markdown.html.HtmlGenerator
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.LinkMap
import org.intellij.markdown.parser.MarkdownParser
import java.net.URI

/**
 * Colors a fenced code block: its language as written after the fence (or null) and its text, to HTML of escaped
 * text in `<span style="color:#rrggbb">` elements (the only style the sanitizer keeps), or null to show it plain.
 */
fun interface CodeHighlighter {
    fun highlight(language: String?, code: String): String?
}

/**
 * GitHub-flavored markdown to HTML that is safe to show in a Swing HTML pane. Raw HTML in the markdown goes
 * through [HtmlSanitizer]: only a small set of formatting tags survives, links must be http(s) or mailto, and
 * `#123` / `@user` become links. As on GitHub in issues and comments, a single newline is a line break.
 */
object MarkdownRenderer {
    /** Links to issues of the same repository use this scheme; the pane opens them in the IDE. */
    const val ISSUE_LINK_PREFIX = "ghinplace-issue:"

    /** Task checkboxes made clickable link here with their index in the document. */
    const val TASK_LINK_PREFIX = "ghinplace-task:"

    private val STRIKETHROUGH = Regex("""<span class="user-del">(.*?)</span>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * The parser reads `<!-- comment -->` followed by `---` as a heading with the comment as its text, which the
     * sanitizer then empties. GitHub shows a rule there (and plain text for `===`, which we drop).
     */
    private val EMPTY_SETEXT_HEADING = Regex("""<h([12])></h\1>""")

    /**
     * [userUrlPrefix] is the server's web URL with a trailing slash, for `@user` links. With [tasks], task
     * checkboxes are links to [TASK_LINK_PREFIX] and their index, in the order of their `[ ]` markers. Fenced code
     * blocks go through [highlighter].
     */
    fun toHtml(markdown: String, userUrlPrefix: String, tasks: Boolean = false, highlighter: CodeHighlighter? = null): String {
        val flavour = Flavour(highlighter)
        val tree = MarkdownParser(flavour, false, CancellationToken.NonCancellable).buildMarkdownTreeFromString(markdown as CharSequence)
        val html = HtmlGenerator(markdown, tree, flavour, false).generateHtml()
            // The generator marks ~~strikethrough~~ with a class, which the sanitizer would drop; Swing knows <s>, not <del>.
            .replace(STRIKETHROUGH, "<s>$1</s>")
        return HtmlSanitizer.sanitize(html, userUrlPrefix, tasks)
            .replace(EMPTY_SETEXT_HEADING) { if (it.groupValues[1] == "2") "<hr>" else "" }
    }

    /** GitHub's flavour, with fenced code blocks colored by [highlighter]. */
    private class Flavour(private val highlighter: CodeHighlighter?) : GFMFlavourDescriptor() {
        override fun createHtmlGeneratingProviders(linkMap: LinkMap, baseURI: URI?): Map<IElementType, GeneratingProvider> {
            val providers = super.createHtmlGeneratingProviders(linkMap, baseURI)
            return if (highlighter == null) providers else providers + (MarkdownElementTypes.CODE_FENCE to CodeFenceProvider(highlighter))
        }
    }

    private class CodeFenceProvider(private val highlighter: CodeHighlighter) : GeneratingProvider {
        override fun processNode(visitor: HtmlGenerator.HtmlGeneratingVisitor, text: String, node: ASTNode) {
            var language: String? = null
            val code = StringBuilder()
            var started = false
            for (child in node.children) {
                when (child.type) {
                    MarkdownTokenTypes.FENCE_LANG -> language = HtmlGenerator.leafText(text, child).toString().trim().substringBefore(' ').ifEmpty { null }
                    MarkdownTokenTypes.CODE_FENCE_CONTENT -> {
                        started = true
                        code.append(HtmlGenerator.trimIndents(child.getTextInNode(text), 0))
                    }
                    // The line end after the opening fence isn't code.
                    MarkdownTokenTypes.EOL -> if (started) code.append('\n')
                    MarkdownTokenTypes.CODE_FENCE_END -> break
                }
            }
            val raw = code.toString().removeSuffix("\n")
            val colored = runCatching { highlighter.highlight(language, raw) }.getOrNull() ?: StringUtil.escapeXmlEntities(raw)
            visitor.consumeHtml("<pre><code>$colored</code></pre>")
        }
    }
}

internal object HtmlSanitizer {
    private val ALLOWED_TAGS = setOf(
        "p", "br", "hr", "a", "em", "i", "strong", "b", "del", "s", "strike", "code", "pre", "kbd", "sub", "sup",
        "blockquote", "ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "thead", "tbody", "tr", "th", "td",
        "img", "span", "div", "details", "summary",
    )

    /** Dropped together with everything inside them. */
    private val DROPPED_WITH_CONTENT = setOf(
        "script", "style", "object", "applet", "embed", "iframe", "frame", "frameset", "form", "textarea", "select",
        "button", "noscript", "head", "title", "template", "svg", "math",
    )

    private val ALLOWED_ATTRIBUTES = mapOf(
        "a" to setOf("href", "title"),
        "img" to setOf("src", "alt", "title", "width", "height"),
        "td" to setOf("align", "colspan", "rowspan"),
        "th" to setOf("align", "colspan", "rowspan"),
        "ol" to setOf("start"),
        "span" to setOf("style"),
    )

    /** The only style kept: a plain text color, as code highlighting writes it. */
    private val SAFE_STYLE = Regex("""^color:\s*#[0-9a-fA-F]{6}$""")

    private val URL_ATTRIBUTES = setOf("href", "src")
    private val SAFE_URL = Regex("^(https?:|mailto:)", RegexOption.IGNORE_CASE)

    /** Elements whose text must not get `#123` / `@user` links. */
    private val NO_LINKIFY = setOf("a", "code", "pre")

    private val TOKEN = Regex("""<!--.*?-->|<(/?)([a-zA-Z][a-zA-Z0-9-]*)((?:[^>"']|"[^"]*"|'[^']*')*)>""", RegexOption.DOT_MATCHES_ALL)
    private val ATTRIBUTE = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)(?:\s*=\s*("[^"]*"|'[^']*'|[^\s"'>]+))?""")
    private val LINE_BREAK = Regex("""\n[ \t]*""")
    private val ISSUE_REF = Regex("""(?<![\w&/#])#(\d+)\b""")
    private val USER_REF = Regex("""(?<![\w/.@])@([A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38})(?![\w-])""")

    fun sanitize(html: String, userUrlPrefix: String, tasks: Boolean = false): String {
        val out = StringBuilder()
        var taskIndex = 0
        val noLinkifyDepth = HashMap<String, Int>()
        var position = 0
        var skipUntilClose: String? = null

        fun text(segment: String) {
            if (skipUntilClose != null || segment.isEmpty()) return
            val linked = if (noLinkifyDepth.values.any { it > 0 }) segment else linkify(segment, userUrlPrefix)
            // GitHub turns a newline inside text into a line break. Code blocks keep theirs, and whitespace between
            // tags (raw HTML on several lines) is layout, not text.
            val keepNewlines = (noLinkifyDepth["pre"] ?: 0) > 0 || segment.isBlank()
            out.append(if (keepNewlines) linked else LINE_BREAK.replace(linked, "<br>"))
        }

        for (match in TOKEN.findAll(html)) {
            text(html.substring(position, match.range.first))
            position = match.range.last + 1
            if (match.value.startsWith("<!--")) continue
            val closing = match.groupValues[1] == "/"
            val tag = match.groupValues[2].lowercase()
            val rest = match.groupValues[3]

            if (skipUntilClose != null) {
                if (closing && tag == skipUntilClose) skipUntilClose = null
                continue
            }
            when {
                // Swing knows neither: show the summary as a bold line above the (always open) content.
                tag == "details" -> out.append(if (closing) "</div>" else "<div>")
                tag == "summary" -> out.append(if (closing) "</b></p>" else "<p><b>▸ ")
                tag in DROPPED_WITH_CONTENT -> if (!closing && !rest.trimEnd().endsWith("/")) skipUntilClose = tag
                tag == "input" -> if (!closing) {
                    val box = checkboxText(rest)
                    if (tasks && box.isNotEmpty() && noLinkifyDepth.values.none { it > 0 }) {
                        out.append("<a href=\"${MarkdownRenderer.TASK_LINK_PREFIX}${taskIndex++}\">").append(box.trimEnd()).append("</a> ")
                    } else {
                        out.append(box)
                    }
                }
                tag !in ALLOWED_TAGS -> Unit // drop the tag, keep its text
                closing -> {
                    out.append("</").append(tag).append('>')
                    if (tag in NO_LINKIFY) noLinkifyDepth.merge(tag, -1, Int::plus)
                }
                else -> {
                    out.append('<').append(tag).append(attributes(tag, rest))
                    if (rest.trimEnd().endsWith("/")) out.append('/') else if (tag in NO_LINKIFY) noLinkifyDepth.merge(tag, 1, Int::plus)
                    out.append('>')
                }
            }
        }
        text(html.substring(position))
        return out.toString()
    }

    private fun attributes(tag: String, raw: String): String {
        val allowed = ALLOWED_ATTRIBUTES[tag] ?: return ""
        val result = StringBuilder()
        for (match in ATTRIBUTE.findAll(raw.trimEnd().removeSuffix("/"))) {
            val name = match.groupValues[1].lowercase()
            if (name !in allowed) continue
            val value = match.groupValues[2].removeSurrounding("\"").removeSurrounding("'")
            if (name in URL_ATTRIBUTES && !SAFE_URL.containsMatchIn(value.trim())) continue
            if (name == "style" && !SAFE_STYLE.matches(value.trim().removeSuffix(";"))) continue
            result.append(' ').append(name).append("=\"").append(value.replace("\"", "&quot;").replace("<", "&lt;")).append('"')
        }
        return result.toString()
    }

    /** Task-list checkboxes become plain characters; any other form control disappears. */
    private fun checkboxText(raw: String): String {
        val lower = raw.lowercase()
        if (!lower.contains("checkbox")) return ""
        return if (Regex("""\bchecked\b""").containsMatchIn(lower)) "☑ " else "☐ "
    }

    private fun linkify(text: String, userUrlPrefix: String): String {
        val withIssues = ISSUE_REF.replace(text) { "<a href=\"${MarkdownRenderer.ISSUE_LINK_PREFIX}${it.groupValues[1]}\">${it.value}</a>" }
        // Do not touch text inside the links just created.
        return withIssues.split(Regex("(?=<a )|(?<=</a>)")).joinToString("") { part ->
            if (part.startsWith("<a ")) part
            else USER_REF.replace(part) { "<a href=\"$userUrlPrefix${it.groupValues[1]}\">${it.value}</a>" }
        }
    }
}
