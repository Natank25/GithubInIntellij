package io.github.natank25.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownRendererTest {
    private fun render(markdown: String) = MarkdownRenderer.toHtml(markdown, "https://github.com/")

    @Test
    fun `renders github flavored markdown`() {
        val html = render("# Title\n\nSome **bold** and ~~gone~~ text.\n\n```kotlin\nval x = 1\n```\n\n| a | b |\n|---|---|\n| 1 | 2 |")
        assertTrue(html, html.contains("<h1>Title</h1>"))
        assertTrue(html, html.contains("<strong>bold</strong>"))
        assertTrue("Swing has no <del>: $html", html.contains("<s>gone</s>"))
        assertTrue(html, html.contains("<pre>") && html.contains("val x = 1"))
        assertTrue(html, html.contains("<table>") && html.contains("<td>2</td>"))
        assertFalse("no wrapper body tag", html.contains("<body"))
    }

    @Test
    fun `links issue and user references`() {
        val html = render("Fixed by #12, thanks @octo-cat!")
        assertTrue(html, html.contains("""<a href="ghinplace-issue:12">#12</a>"""))
        assertTrue(html, html.contains("""<a href="https://github.com/octo-cat">@octo-cat</a>"""))
    }

    @Test
    fun `does not link inside code, links, emails or entities`() {
        val html = render("`#5` and [see #6](https://example.com) and me@example.com and it's")
        assertFalse(html, html.contains("ghinplace-issue:5"))
        assertFalse(html, html.contains("ghinplace-issue:6"))
        assertFalse(html, html.contains("https://github.com/example"))
        assertFalse(html, html.contains("ghinplace-issue:39"))
    }

    @Test
    fun `keeps safe links and images`() {
        val html = render("[site](https://example.com) ![logo](https://example.com/a.png)")
        assertTrue(html, html.contains("""<a href="https://example.com">site</a>"""))
        assertTrue(html, html.contains("""<img src="https://example.com/a.png" alt="logo"/>"""))
    }

    @Test
    fun `removes dangerous html`() {
        val html = render(
            """
            <object classid="javax.swing.JButton"><param name="text" value="x"></object>
            <script>alert(1)</script><style>p { color: red }</style>
            <a href="javascript:alert(1)" onclick="x()">click</a>
            <img src="file:///etc/passwd" onerror="x()">
            <form action="https://evil.example"><input type="text" name="q"></form>
            <iframe src="https://evil.example"></iframe>
            <font color="red">kept text</font>
            """.trimIndent()
        )
        listOf("<object", "<param", "<script", "alert(1)", "<style", "color: red", "javascript:", "onclick", "file:", "onerror",
            "<form", "<input", "<iframe", "<font").forEach { assertFalse("$it in $html", html.contains(it, ignoreCase = true)) }
        assertTrue(html, html.contains("<a>click</a>"))
        assertTrue(html, html.contains("kept text"))
    }

    @Test
    fun `task lists become check marks`() {
        val html = render("- [x] done\n- [ ] todo")
        assertFalse(html, html.contains("<input"))
        assertTrue(html, html.contains("☑") || html.contains("[x]"))
    }

    @Test
    fun `sanitizer escapes quotes in attribute values`() {
        assertEquals(
            """<a href="https://e.com/?q=&quot;x&quot;">l</a>""",
            HtmlSanitizer.sanitize("""<a href='https://e.com/?q="x"'>l</a>""", "https://github.com/"),
        )
    }

    @Test
    fun `a single newline is a line break, as on GitHub, except in code blocks`() {
        val html = render("first line\n**second** line\n\n```\na\nb\n```")
        assertTrue(html, html.contains("first line<br><strong>second</strong> line"))
        assertTrue(html, html.contains("a\nb"))
    }

    @Test
    fun `whitespace between raw HTML tags gets no line breaks`() {
        val html = render("<details>\n<summary>More</summary>\n\nhidden\n</details>")
        assertFalse(html, html.contains("<br>"))
    }

    @Test
    fun `details and summary become tags Swing can show`() {
        val html = render("<details>\n<summary>More</summary>\n\nhidden\n</details>")
        assertFalse(html, html.contains("<details") || html.contains("<summary"))
        assertTrue(html, html.contains("<p><b>▸ More</b></p>"))
        assertTrue(html, html.contains("hidden"))
    }

    @Test
    fun `a rule after an HTML comment stays a rule`() {
        val html = render("<!-- fill this in -->\n---\ntext")
        assertTrue(html, html.contains("<hr>"))
        assertFalse(html, Regex("<h\\d>").containsMatchIn(html))
    }
}
