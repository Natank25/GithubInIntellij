package io.github.natank25.issues.detail

import io.github.natank25.ui.MarkdownRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskListsTest {
    private val body = """
        Steps:
        - [ ] write the plan
        - [x] build it
          * [ ] nested step
        1. [X] numbered
        ```
        - [ ] not a task, code
        ```
        > - [ ] quoted
        Not a task: [ ] here
    """.trimIndent()

    @Test
    fun `the n-th task flips, the rest of the text stays`() {
        assertEquals(body.replace("- [ ] write", "- [x] write"), TaskLists.toggle(body, 0))
        assertEquals(body.replace("- [x] build", "- [ ] build"), TaskLists.toggle(body, 1))
        assertEquals(body.replace("* [ ] nested", "* [x] nested"), TaskLists.toggle(body, 2))
        assertEquals(body.replace("1. [X] numbered", "1. [ ] numbered"), TaskLists.toggle(body, 3))
        assertEquals("code blocks are skipped", body.replace("> - [ ] quoted", "> - [x] quoted"), TaskLists.toggle(body, 4))
        assertNull(TaskLists.toggle(body, 5))
        assertNull(TaskLists.toggle(body, -1))
    }

    @Test
    fun `windows line ends are kept`() {
        assertEquals("- [x] a\r\n- [ ] b\r\n", TaskLists.toggle("- [ ] a\r\n- [ ] b\r\n", 0))
    }

    @Test
    fun `a marker needs a space or the line end after it`() {
        assertNull(TaskLists.toggle("- [ ]not a task", 0))
        assertEquals("- [x]", TaskLists.toggle("- [ ]", 0))
    }

    @Test
    fun `the renderer numbers checkboxes in the same order, and only when asked`() {
        val html = MarkdownRenderer.toHtml(body, "https://github.com/", tasks = true)
        val links = Regex("""ghinplace-task:(\d+)""").findAll(html).map { it.groupValues[1].toInt() }.toList()
        assertEquals(listOf(0, 1, 2, 3, 4), links)
        assertEquals(links.size, (0..10).count { TaskLists.toggle(body, it) != null })
        val plain = MarkdownRenderer.toHtml("- [ ] a", "https://github.com/")
        assertEquals(false, plain.contains("ghinplace-task:"))
        assertEquals(true, plain.contains("☐"))
    }
}
