package io.github.natank25.projects.board

import com.intellij.openapi.components.service
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.ui.plainForSwing

class ProjectBoardEditorTest : BasePlatformTestCase() {
    fun testOneBoardFileAndItsEditor() {
        val file = project.service<ProjectBoardFiles>().file
        assertSame(file, project.service<ProjectBoardFiles>().file)
        val provider = ProjectBoardEditorProvider()
        assertTrue(provider.accept(project, file))
        val editor = provider.createEditor(project, file)
        try {
            assertTrue(editor.component is ProjectBoardPanel)
            assertSame(file, editor.file)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testGitHubTextStaysPlainInSwing() {
        assertEquals(" <html><b>x</b>", plainForSwing("<html><b>x</b>"))
        assertEquals(" <HTML>x", plainForSwing("<HTML>x"))
        assertEquals("In <html> progress", plainForSwing("In <html> progress"))
    }
}
