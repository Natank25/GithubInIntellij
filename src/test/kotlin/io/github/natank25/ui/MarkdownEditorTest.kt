package io.github.natank25.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.fileEditor.TextEditorWithPreview
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.awt.GraphicsEnvironment

class MarkdownEditorTest : BasePlatformTestCase() {

    fun testUsesTheIdeMarkdownEditorWithPreview() {
        val editor = MarkdownEditor(project, testRootDisposable, "# Hello")
        assertTrue("expected the Markdown plugin's split editor, got the plain fallback", editor.hasPreview)
        assertEquals("# Hello", editor.text)
    }

    fun testSettingTextNormalizesLineSeparatorsAndNotifiesListeners() {
        val editor = MarkdownEditor(project, testRootDisposable)
        var changes = 0
        editor.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                changes++
            }
        })
        editor.text = "a\r\nb"
        assertEquals("a\nb", editor.text)
        assertEquals(1, changes)
        editor.text = "a\nb"
        assertEquals("unchanged text does not touch the document", 1, changes)
    }

    fun testReadOnlyWhileNotEditable() {
        val editor = MarkdownEditor(project, testRootDisposable)
        editor.isEditable = false
        assertFalse(editor.isEditable)
        editor.isEditable = true
        assertTrue(editor.isEditable)
    }

    fun testDisposedWithItsParentOrEarlier() {
        val parent = Disposer.newDisposable()
        val editor = MarkdownEditor(project, parent)
        Disposer.dispose(editor)
        assertTrue(Disposer.isDisposed(editor))
        Disposer.dispose(parent)
    }

    fun testTheChosenLayoutIsRememberedForTheNextEditor() {
        // Without a display (CI) the Markdown plugin has no preview and keeps every editor on SHOW_EDITOR
        if (GraphicsEnvironment.isHeadless()) return
        val first = MarkdownEditor(project, testRootDisposable)
        first.layout = TextEditorWithPreview.Layout.SHOW_PREVIEW
        assertEquals(TextEditorWithPreview.Layout.SHOW_PREVIEW, first.layout)
        assertEquals(TextEditorWithPreview.Layout.SHOW_PREVIEW, MarkdownEditor(project, testRootDisposable).layout)

        first.layout = TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW
        assertEquals(TextEditorWithPreview.Layout.SHOW_EDITOR_AND_PREVIEW, MarkdownEditor(project, testRootDisposable).layout)
    }

    override fun tearDown() {
        try {
            PropertiesComponent.getInstance().unsetValue("GHInPlace.markdownEditor.layout")
        } finally {
            super.tearDown()
        }
    }
}
