package io.github.natank25.issues.edit

import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.IssueDraft
import io.github.natank25.api.model.IssueTemplate
import io.github.natank25.api.model.Label
import io.github.natank25.api.model.Milestone

enum class TitleProblem { BLANK, TOO_LONG }

/** The new-issue form's state, kept apart from Swing so templates and validation can be tested. */
class IssueFormModel(
    val labels: List<Label>,
    val users: List<Actor>,
    val milestones: List<Milestone>,
    val templates: List<IssueTemplate>,
) {
    var title = ""
    var body = ""
    var labelIds: Set<String> = emptySet()
    var assigneeIds: Set<String> = emptySet()
    var milestoneId: String? = null

    private var template: IssueTemplate? = null

    /**
     * Switches to [newTemplate] (null for none). Title and body are replaced only while the user has not changed
     * what the previous template put there; the previous template's labels and assignees are swapped for the new ones.
     */
    fun applyTemplate(newTemplate: IssueTemplate?) {
        val previous = template
        if (title.isBlank() || title == previous?.title.orEmpty()) title = newTemplate?.title.orEmpty()
        if (body.isBlank() || body == previous?.body.orEmpty()) body = newTemplate?.body.orEmpty()
        labelIds = labelIds - labelIdsOf(previous) + labelIdsOf(newTemplate)
        assigneeIds = assigneeIds - assigneeIdsOf(previous) + assigneeIdsOf(newTemplate)
        template = newTemplate
    }

    fun validate(): TitleProblem? = when {
        title.isBlank() -> TitleProblem.BLANK
        title.trim().length > MAX_TITLE_LENGTH -> TitleProblem.TOO_LONG
        else -> null
    }

    fun toDraft(): IssueDraft = IssueDraft(
        title = title.trim(),
        body = body,
        labelIds = labels.map { it.id }.filter { it in labelIds },
        assigneeIds = users.mapNotNull { it.id }.filter { it in assigneeIds },
        milestoneId = milestoneId,
    )

    private fun labelIdsOf(template: IssueTemplate?): Set<String> {
        val names = template?.labelNames.orEmpty().map { it.lowercase() }.toSet()
        return labels.filter { it.name.lowercase() in names }.map { it.id }.toSet()
    }

    private fun assigneeIdsOf(template: IssueTemplate?): Set<String> {
        val logins = template?.assigneeLogins.orEmpty().map { it.lowercase() }.toSet()
        return users.filter { it.login.lowercase() in logins }.mapNotNull { it.id }.toSet()
    }

    companion object {
        /** GitHub's limit for issue titles. */
        const val MAX_TITLE_LENGTH = 256
    }
}
