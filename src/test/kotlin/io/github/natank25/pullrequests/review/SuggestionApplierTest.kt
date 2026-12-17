package io.github.natank25.pullrequests.review

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.EditorFactory
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class SuggestionApplierTest : BasePlatformTestCase() {
    private fun applied(text: String, range: IntRange, suggested: List<String>): String {
        val document = EditorFactory.getInstance().createDocument(text)
        WriteCommandAction.runWriteCommandAction(project) { SuggestionApplier.replaceLines(document, range, suggested) }
        return document.text
    }

    fun testLinesAreReplaced() {
        assertEquals("a\nX\nY\nZ\nd\n", applied("a\nb\nc\nd\n", 1..2, listOf("X", "Y", "Z")))
        assertEquals("a\nb\nc\nX", applied("a\nb\nc\nd", 3..3, listOf("X")))
    }

    fun testAnEmptySuggestionDeletesTheLines() {
        assertEquals("a\nd\n", applied("a\nb\nc\nd\n", 1..2, emptyList()))
        assertEquals("a\nb", applied("a\nb\nc", 2..2, emptyList()))
        assertEquals("", applied("a", 0..0, emptyList()))
    }
}
