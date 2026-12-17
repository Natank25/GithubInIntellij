package io.github.natank25.ui

import com.intellij.ide.BrowserUtil
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBHtmlPane
import com.intellij.ui.components.JBHtmlPaneConfiguration
import com.intellij.ui.components.JBHtmlPaneStyleConfiguration
import com.intellij.util.ui.ExtendableHTMLViewFactory
import com.intellij.util.ui.JBUI
import java.awt.Color
import javax.swing.event.HyperlinkEvent
import javax.swing.text.html.StyleSheet

/**
 * A read-only, word-wrapping pane that shows markdown, rendered the way the IDE renders it (the platform's
 * [JBHtmlPane], as in Quick Documentation and the bundled GitHub plugin's comments: its fonts, code blocks,
 * quotes and spacing; code blocks colored by the IDE). The HTML still comes from [MarkdownRenderer], which
 * sanitizes it. Issue links (`#123`) call [onIssueLink]; other links open in the browser.
 */
class MarkdownPane(
    private val userUrlPrefix: String,
    private val onIssueLink: (Int) -> Unit,
    /** Gets every activated link first; returns true when it handled it. */
    private val onLink: (String) -> Boolean = { false },
) : JBHtmlPane(
    JBHtmlPaneStyleConfiguration(),
    JBHtmlPaneConfiguration.builder()
        .extensions(ExtendableHTMLViewFactory.Extensions.WORD_WRAP)
        .customStyleSheetProvider { extraRules() }
        .build(),
) {

    init {
        isOpaque = false
        border = JBUI.Borders.empty()
        putClientProperty(HONOR_DISPLAY_PROPERTIES, true)
        addHyperlinkListener { event ->
            if (event.eventType != HyperlinkEvent.EventType.ACTIVATED) return@addHyperlinkListener
            val target = event.description ?: return@addHyperlinkListener
            if (onLink(target)) return@addHyperlinkListener
            if (target.startsWith(MarkdownRenderer.TASK_LINK_PREFIX)) {
                target.removePrefix(MarkdownRenderer.TASK_LINK_PREFIX).toIntOrNull()?.let { onTaskToggle?.invoke(it) }
                return@addHyperlinkListener
            }
            if (target.startsWith(MarkdownRenderer.ISSUE_LINK_PREFIX)) {
                target.removePrefix(MarkdownRenderer.ISSUE_LINK_PREFIX).toIntOrNull()?.let(onIssueLink)
            } else if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
                BrowserUtil.browse(target)
            }
        }
    }

    /** Set before [setMarkdown]: task checkboxes become links, and this gets the clicked one's index. */
    var onTaskToggle: ((Int) -> Unit)? = null

    fun setMarkdown(markdown: String) =
        setTrustedHtml(MarkdownRenderer.toHtml(markdown, userUrlPrefix, tasks = onTaskToggle != null, highlighter = IdeCodeHighlighter))

    /** Shows HTML built by this plugin. Anything taken from GitHub must already be escaped or sanitized. */
    fun setTrustedHtml(html: String) {
        text = "<html><body>$html</body></html>"
        caretPosition = 0
    }

    private companion object {
        /**
         * What the platform's sheet leaves to the look and feel (missing in tests) or doesn't style: bold, italics,
         * strikethrough, link color, list markers, table borders.
         */
        fun extraRules() = StyleSheet().apply {
            val rule = hex(JBColor.border())
            addRule("a { color: ${hex(JBUI.CurrentTheme.Link.Foreground.ENABLED)}; }")
            addRule("b, strong { font-weight: bold; }")
            addRule("i, em { font-style: italic; }")
            addRule("del, s, strike { text-decoration: line-through; }")
            addRule("h1, h2, h3, h4, h5, h6 { font-weight: bold; }")
            addRule("ul { list-style-type: disc; }")
            addRule("ol { list-style-type: decimal; }")
            addRule("ul ul { list-style-type: circle; }")
            addRule("table { border-collapse: collapse; }")
            addRule("th, td { border: 1px solid $rule; padding: 2px 6px; }")
            addRule("th { font-weight: bold; }")
        }

        fun hex(color: Color) = "#%02x%02x%02x".format(color.red, color.green, color.blue)
    }
}
