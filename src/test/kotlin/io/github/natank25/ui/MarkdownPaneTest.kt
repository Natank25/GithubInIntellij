package io.github.natank25.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.swing.text.View
import javax.swing.text.html.CSS
import javax.swing.text.html.HTMLDocument

/** The pane must style markdown on its own: without the look and feel's sheet (as here), nothing else does. */
class MarkdownPaneTest {
    private val pane = MarkdownPane("https://github.com/", onIssueLink = {}).apply {
        setMarkdown("# Big\n\nplain **bold** *slanted*\n\n- dot\n\n1. one")
    }
    private val document = pane.document as HTMLDocument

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

    @Test
    fun `bold and italic text are styled`() {
        assertTrue(font("bold").isBold)
        assertTrue(font("slanted").isItalic)
        assertTrue(!font("plain").isBold)
    }

    @Test
    fun `headings are bigger and bold`() {
        assertTrue(font("Big").isBold)
        assertTrue("${font("Big").size} vs ${font("plain").size}", font("Big").size > font("plain").size)
    }

    @Test
    fun `lists have markers`() {
        val sheet = document.styleSheet
        assertEquals("disc", sheet.getRule("ul").getAttribute(CSS.Attribute.LIST_STYLE_TYPE)?.toString())
        assertEquals("decimal", sheet.getRule("ol").getAttribute(CSS.Attribute.LIST_STYLE_TYPE)?.toString())
    }
}
