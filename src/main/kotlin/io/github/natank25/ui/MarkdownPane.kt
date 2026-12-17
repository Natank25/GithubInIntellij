package io.github.natank25.ui

import com.intellij.ide.BrowserUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.HTMLEditorKitBuilder
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.Color
import javax.swing.JEditorPane
import javax.swing.event.HyperlinkEvent
import javax.swing.text.html.StyleSheet

/**
 * A read-only, word-wrapping pane that shows markdown. Issue links (`#123`) call [onIssueLink]; other links open
 * in the browser.
 */
class MarkdownPane(
    private val userUrlPrefix: String,
    private val onIssueLink: (Int) -> Unit,
    /** Gets every activated link first; returns true when it handled it. */
    private val onLink: (String) -> Boolean = { false },
) : JEditorPane() {

    init {
        // Add to the kit's own style sheet: withStyleSheet() would replace the default one, and with it the rules
        // that make headings, bold, italics, links and list markers look like anything.
        editorKit = HTMLEditorKitBuilder().withWordWrapViewFactory().build().also { addRules(it.styleSheet) }
        isEditable = false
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

    fun setMarkdown(markdown: String) = setTrustedHtml(MarkdownRenderer.toHtml(markdown, userUrlPrefix, tasks = onTaskToggle != null))

    /** Shows HTML built by this plugin. Anything taken from GitHub must already be escaped or sanitized. */
    fun setTrustedHtml(html: String) {
        text = "<html><body>$html</body></html>"
        caretPosition = 0
    }

    /**
     * Every rule markdown needs, including the basics (bold, heading sizes, list markers): the IDE's default sheet
     * comes from the look and feel and is missing in tests, so nothing here relies on it.
     */
    private fun addRules(sheet: StyleSheet) = with(sheet) {
        val codeBackground = hex(JBColor(Color(0xF0F1F3), Color(0x2B2D30)))
        val quote = hex(UIUtil.getContextHelpForeground())
        val rule = hex(JBColor.border())
        val link = hex(JBUI.CurrentTheme.Link.Foreground.ENABLED)
        addRule("body { margin: 0; }")
        addRule("p { margin-top: 0; margin-bottom: 6px; }")
        addRule("b, strong { font-weight: bold; }")
        addRule("i, em { font-style: italic; }")
        addRule("del, s, strike { text-decoration: line-through; }")
        addRule("a { color: $link; text-decoration: none; }")
        addRule("code, kbd { font-family: monospace; background-color: $codeBackground; }")
        addRule("pre { font-family: monospace; background-color: $codeBackground; padding: 6px; margin-top: 0; margin-bottom: 6px; }")
        addRule("blockquote { color: $quote; margin: 0 0 6px 0; padding-left: 8px; border-left: 3px solid $rule; }")
        addRule("table { border-collapse: collapse; margin-bottom: 6px; }")
        addRule("th, td { border: 1px solid $rule; padding: 2px 6px; }")
        addRule("th { font-weight: bold; }")
        addRule("h1, h2, h3, h4, h5, h6 { font-weight: bold; margin-top: 8px; margin-bottom: 4px; }")
        HEADING_SIZES.forEachIndexed { index, percent -> addRule("h${index + 1} { font-size: $percent%; }") }
        addRule("ul { list-style-type: disc; margin-top: 0; margin-bottom: 6px; margin-left: 18px; }")
        addRule("ol { list-style-type: decimal; margin-top: 0; margin-bottom: 6px; margin-left: 22px; }")
        addRule("ul ul { list-style-type: circle; margin-bottom: 0; }")
        addRule("ol ol, ol ul, ul ol { margin-bottom: 0; }")
        addRule("li { margin-top: 1px; }")
        addRule("hr { border-top: 1px solid $rule; margin: 6px 0; }")
    }

    private companion object {
        /** h1 to h6, relative to the body text, roughly GitHub's. */
        val HEADING_SIZES = listOf(160, 140, 120, 105, 100, 95)
    }

    private fun hex(color: Color) = "#%02x%02x%02x".format(color.red, color.green, color.blue)
}
