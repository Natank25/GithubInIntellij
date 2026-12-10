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
        editorKit = HTMLEditorKitBuilder().withWordWrapViewFactory().withStyleSheet(styleSheet()).build()
        isEditable = false
        isOpaque = false
        border = JBUI.Borders.empty()
        putClientProperty(HONOR_DISPLAY_PROPERTIES, true)
        addHyperlinkListener { event ->
            if (event.eventType != HyperlinkEvent.EventType.ACTIVATED) return@addHyperlinkListener
            val target = event.description ?: return@addHyperlinkListener
            if (onLink(target)) return@addHyperlinkListener
            if (target.startsWith(MarkdownRenderer.ISSUE_LINK_PREFIX)) {
                target.removePrefix(MarkdownRenderer.ISSUE_LINK_PREFIX).toIntOrNull()?.let(onIssueLink)
            } else if (target.startsWith("http://") || target.startsWith("https://") || target.startsWith("mailto:")) {
                BrowserUtil.browse(target)
            }
        }
    }

    fun setMarkdown(markdown: String) = setTrustedHtml(MarkdownRenderer.toHtml(markdown, userUrlPrefix))

    /** Shows HTML built by this plugin. Anything taken from GitHub must already be escaped or sanitized. */
    fun setTrustedHtml(html: String) {
        text = "<html><body>$html</body></html>"
        caretPosition = 0
    }

    private fun styleSheet() = StyleSheet().apply {
        val codeBackground = hex(JBColor(Color(0xF0F1F3), Color(0x2B2D30)))
        val quote = hex(UIUtil.getContextHelpForeground())
        val rule = hex(JBColor.border())
        addRule("body { margin: 0; }")
        addRule("p { margin-top: 0; margin-bottom: 6px; }")
        addRule("code { font-family: monospace; background-color: $codeBackground; }")
        addRule("pre { font-family: monospace; background-color: $codeBackground; padding: 6px; margin-top: 0; margin-bottom: 6px; }")
        addRule("blockquote { color: $quote; margin: 0 0 6px 0; padding-left: 8px; border-left: 3px solid $rule; }")
        addRule("table { border-collapse: collapse; margin-bottom: 6px; }")
        addRule("th, td { border: 1px solid $rule; padding: 2px 6px; }")
        addRule("h1, h2, h3, h4, h5, h6 { margin-top: 6px; margin-bottom: 4px; }")
        addRule("ul, ol { margin-top: 0; margin-bottom: 6px; }")
    }

    private fun hex(color: Color) = "#%02x%02x%02x".format(color.red, color.green, color.blue)
}
