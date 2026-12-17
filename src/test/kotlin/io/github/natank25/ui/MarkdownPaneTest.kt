package io.github.natank25.ui

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import javax.swing.text.View
import javax.swing.text.html.CSS
import javax.swing.text.html.HTMLDocument

/**
 * The pane is the platform's HTML pane; it must still style bold, italics and list markers itself, since without
 * the look and feel's sheet (as here) nothing else does.
 */
class MarkdownPaneTest : BasePlatformTestCase() {
    private lateinit var pane: MarkdownPane
    private val document get() = pane.document as HTMLDocument

    override fun setUp() {
        super.setUp()
        pane = MarkdownPane("https://github.com/", onIssueLink = {}).apply {
            setMarkdown("# Big\n\nplain **bold** *slanted*\n\n- dot\n\n1. one\n\n```xml\n<a href=\"x\">t</a>\n```")
        }
    }

    /** The font Swing paints [text] with: CSS is applied to the views, not to the document's elements. */
    private fun font(text: String): java.awt.Font {
        val root = pane.ui.getRootView(pane).apply { setSize(600f, 400f) } // lays out the paragraphs' rows
        fun find(view: View): View? {
            if (view.viewCount == 0) {
                val content = document.getText(view.startOffset, view.endOffset - view.startOffset)
                return view.takeIf { content.trim() == text }
            }
            return (0 until view.viewCount).firstNotNullOfOrNull { find(view.getView(it)) }
        }
        val view = find(root) ?: error("no view with text '$text'")
        return document.styleSheet.getFont(view.attributes)
    }

    fun testBoldAndItalicTextAreStyled() {
        assertTrue(font("bold").isBold)
        assertTrue(font("slanted").isItalic)
        assertTrue(!font("plain").isBold)
    }

    fun testHeadingsAreBiggerAndBold() {
        assertTrue(font("Big").isBold)
        assertTrue("${font("Big").size} vs ${font("plain").size}", font("Big").size > font("plain").size)
    }

    fun testListsHaveMarkers() {
        val sheet = document.styleSheet
        assertEquals("disc", sheet.getRule("ul").getAttribute(CSS.Attribute.LIST_STYLE_TYPE)?.toString())
        assertEquals("decimal", sheet.getRule("ol").getAttribute(CSS.Attribute.LIST_STYLE_TYPE)?.toString())
    }

    fun testCodeBlocksAreColoredByTheIde() {
        assertNotNull(IdeCodeHighlighter.find("xml"))
        assertNotNull("by extension", IdeCodeHighlighter.find("HTM"))
        assertNull(IdeCodeHighlighter.find("no-such-language"))
        val code = IdeCodeHighlighter.highlight("xml", "<a href=\"x\">t</a>")!!
        assertTrue(code, code.contains("&lt;"))
        assertFalse("text is escaped", code.contains("<a "))
        assertEquals("<a href=\"x\">t</a>", document.getText(0, document.length).lines().first { it.contains("href") }.trim())
    }
}
