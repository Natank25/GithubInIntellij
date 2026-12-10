package io.github.natank25.issues.edit

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.IssueDraft
import io.github.natank25.api.model.IssueTemplate
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IssueFormModelTest {
    private val bug = Label("L_bug", "bug", "d73a4a", null)
    private val feature = Label("L_feat", "Enhancement", "a2eeef", null)
    private val triage = Label("L_triage", "triage", "ededed", null)
    private val octocat = Actor("octocat", "a", "u", id = "U_1")
    private val hubot = Actor("hubot", "b", "v", id = "U_2")
    private val bugTemplate = IssueTemplate("Bug report", "Report a bug", "[Bug]: ", "## Steps\n", listOf("bug", "triage"), listOf("octocat"))
    private val featureTemplate = IssueTemplate("Feature", null, "[Feature]: ", "## Idea\n", listOf("enhancement"), emptyList())

    private fun model() = IssueFormModel(listOf(bug, feature, triage), listOf(octocat, hubot), listOf(Milestone("M_1", 1, "v1", null)), listOf(bugTemplate, featureTemplate))

    @Test
    fun `template fills an empty form`() {
        val form = model()
        form.applyTemplate(bugTemplate)
        assertEquals("[Bug]: ", form.title)
        assertEquals("## Steps\n", form.body)
        assertEquals(setOf("L_bug", "L_triage"), form.labelIds)
        assertEquals(setOf("U_1"), form.assigneeIds)
    }

    @Test
    fun `switching templates swaps template values but keeps user edits`() {
        val form = model()
        form.labelIds = setOf("L_triage") // chosen by the user before picking a template
        form.applyTemplate(bugTemplate)
        form.title = "[Bug]: crash on start"
        form.applyTemplate(featureTemplate)

        assertEquals("user-typed title is kept", "[Bug]: crash on start", form.title)
        assertEquals("untouched body follows the template", "## Idea\n", form.body)
        assertEquals("label names match case-insensitively", setOf("L_feat"), form.labelIds)
        assertEquals(emptySet<String>(), form.assigneeIds)

        form.applyTemplate(null)
        assertEquals("", form.body)
        assertEquals(emptySet<String>(), form.labelIds)
    }

    @Test
    fun `title validation`() {
        val form = model()
        assertEquals(TitleProblem.BLANK, form.validate())
        form.title = "   "
        assertEquals(TitleProblem.BLANK, form.validate())
        form.title = "x".repeat(IssueFormModel.MAX_TITLE_LENGTH + 1)
        assertEquals(TitleProblem.TOO_LONG, form.validate())
        form.title = " fine "
        assertNull(form.validate())
    }

    @Test
    fun `draft trims the title and orders ids like the repository lists`() {
        val form = model()
        form.title = "  Crash  "
        form.body = "body"
        form.labelIds = setOf("L_triage", "L_bug")
        form.assigneeIds = setOf("U_2")
        form.milestoneId = "M_1"
        assertEquals(IssueDraft("Crash", "body", listOf("L_bug", "L_triage"), listOf("U_2"), "M_1"), form.toDraft())
    }
}
