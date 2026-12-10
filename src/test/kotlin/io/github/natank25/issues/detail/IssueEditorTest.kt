package io.github.natank25.issues.detail

import com.intellij.openapi.components.service
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates

class IssueEditorTest : BasePlatformTestCase() {
    // An unreachable host: no token is found for it (not even through gh), so nothing goes to the network.
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")

    override fun tearDown() {
        try {
            val manager = FileEditorManager.getInstance(project)
            manager.openFiles.forEach(manager::closeFile)
        } finally {
            super.tearDown()
        }
    }

    fun testOpeningTheSameIssueTwiceReusesItsTab() {
        IssueEditorOpener.open(project, repo, 17)
        IssueEditorOpener.open(project, repo, 17)
        IssueEditorOpener.open(project, repo, 18)

        val open = FileEditorManager.getInstance(project).openFiles.filterIsInstance<IssueVirtualFile>()
        assertEquals(listOf(17, 18), open.map { it.number }.sorted())
        assertSame(project.service<IssueFiles>().get(repo, 17), open.first { it.number == 17 })
    }

    // The light-test FileEditorManager only creates text editors, so the provider is checked directly.
    fun testProviderCreatesTheIssueEditorForIssueFilesOnly() {
        val provider = IssueFileEditorProvider()
        val file = project.service<IssueFiles>().get(repo, 17)
        assertTrue(provider.accept(project, file))
        assertFalse(provider.accept(project, myFixture.configureByText("a.txt", "").virtualFile))
        assertEquals(FileEditorPolicy.HIDE_DEFAULT_EDITOR, provider.policy)
        val editor = provider.createEditor(project, file)
        try {
            assertInstanceOf(editor, IssueFileEditor::class.java)
            assertSame(file, editor.file)
        } finally {
            Disposer.dispose(editor)
        }
    }

    fun testTabTitleUsesTheLoadedIssue() {
        val file = project.service<IssueFiles>().get(repo, 5)
        assertEquals("#5", IssueTabTitleProvider().getEditorTabTitle(project, file))
    }
}
