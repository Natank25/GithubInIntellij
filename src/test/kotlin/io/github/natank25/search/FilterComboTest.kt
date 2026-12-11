package io.github.natank25.search

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import io.github.natank25.pullrequests.list.DraftFilter
import io.github.natank25.pullrequests.list.PullRequestFilter
import io.github.natank25.pullrequests.list.PullRequestFilterBar
import io.github.natank25.pullrequests.list.PullRequestStateFilter

class FilterComboTest : BasePlatformTestCase() {
    fun testCrossShowsOnlyAwayFromTheDefault() {
        val combo = FilterCombo("Draft", DraftFilter.ANY)
        val chosen = mutableListOf<DraftFilter>()
        combo.onSelect { chosen += it }
        combo.fill(DraftFilter.ANY, DraftFilter.entries.map { FilterChoice(it.name, it) })
        assertFalse(combo.isClearable)

        combo.selectedIndex = DraftFilter.entries.indexOf(DraftFilter.DRAFT)
        assertTrue(combo.isClearable)

        combo.clear()
        assertFalse(combo.isClearable)
        assertEquals("clearing is a user choice of the default", listOf(DraftFilter.DRAFT, DraftFilter.ANY), chosen)
    }

    fun testClearingOneFilterKeepsTheOthers() {
        val bar = PullRequestFilterBar()
        val changes = mutableListOf<PullRequestFilter>()
        bar.onChange = { changes += it }
        bar.setFilter(PullRequestFilter(state = PullRequestStateFilter.MERGED, author = PersonFilter.Me, draft = DraftFilter.READY))
        assertTrue(bar.state.isClearable)
        assertTrue(bar.author.isClearable)
        assertFalse("review is at its default", bar.review.isClearable)

        bar.author.clear()
        assertEquals(PullRequestFilter(state = PullRequestStateFilter.MERGED, draft = DraftFilter.READY), changes.single())
        assertFalse(bar.author.isClearable)
        assertTrue(bar.state.isClearable)
    }
}

class FilterComboSizeTest : BasePlatformTestCase() {
    fun testSizedToTheShownChoiceNotTheWidest() {
        val combo = FilterCombo<String?>("Label", null)
        combo.fill(null, listOf(FilterChoice("Any", null), FilterChoice("x".repeat(200), "long"), FilterChoice("bug", "bug")))
        assertEquals("Label", combo.closedText(FilterChoice("Any", null)))
        val atDefault = combo.preferredSize.width
        combo.selectedIndex = 2
        assertEquals("Label: bug", combo.closedText(FilterChoice("bug", "bug")))
        val withBug = combo.preferredSize.width
        assertTrue("$atDefault < $withBug", atDefault < withBug)
        combo.selectedIndex = 1
        assertTrue("capped: ${combo.preferredSize.width}", combo.preferredSize.width <= com.intellij.util.ui.JBUI.scale(180))
        assertTrue("an unselected long label does not widen the box", withBug < com.intellij.util.ui.JBUI.scale(180))
    }
}
