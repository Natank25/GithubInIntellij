package io.github.natank25.pullrequests.list

import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.WrapLayout
import com.intellij.util.ui.components.BorderLayoutPanel
import io.github.natank25.MyMessageBundle
import io.github.natank25.api.model.Actor
import io.github.natank25.api.model.Label
import io.github.natank25.search.FilterChoice
import io.github.natank25.search.FilterChoices
import io.github.natank25.search.FilterCombo
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchSort
import java.awt.FlowLayout
import javax.swing.JPanel
import javax.swing.event.DocumentEvent

/**
 * Search field plus state, author, assignee, review, draft, label and sort drop-downs. Calls [onChange] with the
 * new filter on every user edit; [setFilter] updates the controls without calling it.
 */
class PullRequestFilterBar : BorderLayoutPanel() {
    var onChange: (PullRequestFilter) -> Unit = {}

    private var filter = PullRequestFilter()
    private var updating = false

    private val search = SearchTextField(false).apply {
        textEditor.emptyText.text = MyMessageBundle.message("pr.filter.search.placeholder")
    }
    private val defaults = PullRequestFilter()
    internal val state = FilterCombo(MyMessageBundle.message("filter.state"), defaults.state)
    internal val author = FilterCombo(MyMessageBundle.message("filter.author"), defaults.author)
    internal val assignee = FilterCombo(MyMessageBundle.message("filter.assignee"), defaults.assignee)
    internal val review = FilterCombo(MyMessageBundle.message("pr.filter.review"), defaults.review)
    internal val draft = FilterCombo(MyMessageBundle.message("pr.filter.draft"), defaults.draft)
    internal val label = FilterCombo(MyMessageBundle.message("filter.label"), defaults.labels.firstOrNull())
    internal val sort = FilterCombo(MyMessageBundle.message("filter.sort"), defaults.sort)

    private var users: List<Actor> = emptyList()
    private var labels: List<Label> = emptyList()

    init {
        border = JBUI.Borders.empty(4, 6)
        addToTop(search)
        addToCenter(JPanel(WrapLayout(FlowLayout.LEFT, JBUI.scale(4), JBUI.scale(4))).apply {
            border = JBUI.Borders.emptyTop(2)
            listOf(state, author, assignee, review, draft, label, sort).forEach { add(it.component) }
        })
        rebuildChoices()

        search.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) = edit { it.copy(text = search.text) }
        })
        state.onSelect { v -> edit { it.copy(state = v) } }
        author.onSelect { v -> edit { it.copy(author = v) } }
        assignee.onSelect { v -> edit { it.copy(assignee = v) } }
        review.onSelect { v -> edit { it.copy(review = v) } }
        draft.onSelect { v -> edit { it.copy(draft = v) } }
        label.onSelect { v -> edit { it.copy(labels = listOfNotNull(v)) } }
        sort.onSelect { v -> edit { it.copy(sort = v) } }
    }

    fun setFilter(newFilter: PullRequestFilter) {
        filter = newFilter
        rebuildChoices()
    }

    /** Fills the drop-downs with the repository's users and labels. */
    fun setMetadata(users: List<Actor>, labels: List<Label>) {
        this.users = users
        this.labels = labels
        rebuildChoices()
    }

    private fun edit(transform: (PullRequestFilter) -> PullRequestFilter) {
        if (updating) return
        val next = transform(filter)
        if (next == filter) return
        filter = next
        rebuildChoices()
        onChange(next)
    }

    private fun rebuildChoices() {
        updating = true
        try {
            if (search.text != filter.text) search.text = filter.text
            state.fill(filter.state, PullRequestStateFilter.entries.map { FilterChoice(stateText(it), it) })
            author.fill(filter.author, FilterChoices.people(users, includeNobody = false, current = filter.author))
            assignee.fill(filter.assignee, FilterChoices.people(users, includeNobody = true, current = filter.assignee))
            review.fill(filter.review, ReviewFilter.entries.map { FilterChoice(reviewText(it), it) })
            draft.fill(filter.draft, DraftFilter.entries.map { FilterChoice(draftText(it), it) })
            label.fill(filter.labels.firstOrNull(), FilterChoices.labels(labels, filter.labels.firstOrNull()))
            sort.fill(filter.sort, FilterChoices.sorts())
        } finally {
            updating = false
        }
    }

    private fun stateText(state: PullRequestStateFilter) = when (state) {
        PullRequestStateFilter.OPEN -> MyMessageBundle.message("filter.state.open")
        PullRequestStateFilter.CLOSED -> MyMessageBundle.message("filter.state.closed")
        PullRequestStateFilter.MERGED -> MyMessageBundle.message("pr.filter.state.merged")
        PullRequestStateFilter.ALL -> MyMessageBundle.message("filter.state.all")
    }

    private fun reviewText(review: ReviewFilter) = when (review) {
        ReviewFilter.ANY -> FilterChoices.anyText()
        ReviewFilter.REQUESTED_FROM_ME -> MyMessageBundle.message("pr.filter.review.requested")
        ReviewFilter.REVIEWED_BY_ME -> MyMessageBundle.message("pr.filter.review.reviewed")
        ReviewFilter.NONE -> MyMessageBundle.message("pr.filter.review.none")
        ReviewFilter.REQUIRED -> MyMessageBundle.message("pr.review.required")
        ReviewFilter.APPROVED -> MyMessageBundle.message("pr.review.approved")
        ReviewFilter.CHANGES_REQUESTED -> MyMessageBundle.message("pr.review.changes.requested")
    }

    private fun draftText(draft: DraftFilter) = when (draft) {
        DraftFilter.ANY -> FilterChoices.anyText()
        DraftFilter.DRAFT -> MyMessageBundle.message("pr.filter.draft.only")
        DraftFilter.READY -> MyMessageBundle.message("pr.filter.draft.ready")
    }
}
