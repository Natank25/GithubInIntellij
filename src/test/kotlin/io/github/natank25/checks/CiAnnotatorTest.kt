package io.github.natank25.checks

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.service
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.api.GitHubServer
import io.github.natank25.api.RepoCoordinates
import io.github.natank25.api.model.AnnotationLevel
import io.github.natank25.api.model.CheckAnnotation
import io.github.natank25.api.model.CheckRun
import io.github.natank25.api.model.RunState

class CiAnnotatorTest : BasePlatformTestCase() {
    private val repo = RepoCoordinates(GitHubServer("example.invalid", "https://example.invalid", "https://example.invalid/api/graphql"), "octo", "hello")
    private val run = CheckRun(77, "test", RunState.FAILURE, "https://example.invalid/octo/hello/runs/77", 3, fromActions = true)
    private val commitText = "line1\nline2\n  fooo()\nline4\nline5\nval x = 1\nval y = 2\n"

    private val annotations = listOf(
        CheckAnnotation("Main.txt", 3, 3, 3, 7, AnnotationLevel.FAILURE, "Compilation error", "Unresolved reference: fooo\nmore", null),
        CheckAnnotation("Main.txt", 6, 7, null, null, AnnotationLevel.WARNING, null, "Unused variables", "detekt"),
        CheckAnnotation("Main.txt", 2, 2, null, null, AnnotationLevel.NOTICE, null, "A note", null),
        CheckAnnotation(".github", 1, 1, null, null, AnnotationLevel.FAILURE, null, "Process completed with exit code 1.", null),
    )

    override fun tearDown() {
        try {
            project.service<CiAnnotationsService>().setLoaded(null)
        } finally {
            super.tearDown()
        }
    }

    private fun show(text: String): List<Triple<String, HighlightSeverity, String>> {
        val file = myFixture.configureByText("Main.txt", text)
        val checks = CommitChecks("abc", listOf(run), annotations.map { CiAnnotation(run, it) })
        project.service<CiAnnotationsService>().setLoaded(
            CiAnnotationsService.Loaded(repo, file.virtualFile.parent, checks, mapOf("Main.txt" to commitText)),
        )
        return myFixture.doHighlighting()
            .filter { it.description?.startsWith("CI (") == true }
            .sortedBy { it.startOffset }
            .map { Triple(it.description, it.severity, text.substring(it.startOffset, it.endOffset)) }
    }

    fun testAnnotationsOnTheirLines() {
        assertEquals(
            listOf(
                Triple("CI (test): A note", HighlightSeverity.WEAK_WARNING, "line2"),
                Triple("CI (test): Unresolved reference: fooo", HighlightSeverity.ERROR, "fooo"),
                Triple("CI (test): Unused variables", HighlightSeverity.WARNING, "val x = 1\nval y = 2"),
            ),
            show(commitText),
        )
    }

    fun testLinesMovedByLocalEditsFollowAndChangedLinesAreDropped() {
        val edited = "new1\nnew2\nline1\nline2\n  fooo()\nline4\nline5\nval x = 1\nval y = 3\n"
        assertEquals(
            listOf(
                Triple("CI (test): A note", HighlightSeverity.WEAK_WARNING, "line2"),
                Triple("CI (test): Unresolved reference: fooo", HighlightSeverity.ERROR, "fooo"),
            ),
            show(edited),
        )
    }

    fun testFixesOfAGitHubActionsCheck() {
        show(commitText)
        myFixture.editor.caretModel.moveToOffset(commitText.indexOf("fooo") + 1)
        val texts = myFixture.availableIntentions.map { it.text }
        assertTrue(texts.toString(), "Re-run job 'test'" in texts)
        assertTrue(texts.toString(), "Show log of 'test'" in texts)
        assertTrue(texts.toString(), "Open check 'test' in browser" in texts)
    }

    fun testNothingForOtherFiles() {
        myFixture.configureByText("Other.txt", commitText)
        val checks = CommitChecks("abc", listOf(run), annotations.map { CiAnnotation(run, it) })
        project.service<CiAnnotationsService>().setLoaded(CiAnnotationsService.Loaded(repo, myFixture.file.virtualFile.parent, checks, emptyMap()))
        assertEmpty(myFixture.doHighlighting().filter { it.description?.startsWith("CI (") == true })
    }
}
