package io.github.natank25.issues.list

import io.github.natank25.search.MilestoneFilter
import io.github.natank25.search.PersonFilter
import io.github.natank25.search.SearchSort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SavedFiltersTest {
    private val mine = IssueFilter(assignee = PersonFilter.Me)
    private val bugs = IssueFilter(state = StateFilter.ALL, author = PersonFilter.User("mona"), labels = listOf("bug", "needs triage"),
        milestone = MilestoneFilter.Titled("v1: \"first\""), sort = SearchSort.MOST_COMMENTED, text = "crash in:title")

    @Test
    fun `saving a name again replaces that filter in place`() {
        val saved = SavedFilters().save("Mine", mine).save("Bugs", bugs).save(" mine ", IssueFilter(assignee = PersonFilter.Nobody))
        assertEquals(listOf("mine", "Bugs"), saved.filters.map { it.name })
        assertEquals(PersonFilter.Nobody, saved.named("MINE")!!.filter.assignee)
        assertEquals("blank names aren't saved", saved, saved.save("  ", mine))
    }

    @Test
    fun `the applied filter is the saved one equal to it`() {
        val saved = SavedFilters().save("Mine", mine).save("Bugs", bugs)
        assertEquals("Bugs", saved.matching(bugs)?.name)
        assertNull(saved.matching(IssueFilter()))
    }

    @Test
    fun `rename keeps names unique and follows the start filter`() {
        val saved = SavedFilters().save("Mine", mine).save("Bugs", bugs).startWith("mine")
        assertEquals("taken", saved, saved.rename("Mine", "bugs"))
        val renamed = saved.rename("Mine", "Assigned")
        assertEquals(listOf("Assigned", "Bugs"), renamed.filters.map { it.name })
        assertEquals("Assigned", renamed.startName)
        assertEquals(mine, renamed.start)
    }

    @Test
    fun `deleting the start filter goes back to open issues`() {
        val saved = SavedFilters().save("Mine", mine).startWith("Mine").delete("mine")
        assertEquals(emptyList<SavedFilter>(), saved.filters)
        assertNull(saved.startName)
        assertEquals(IssueFilter(), saved.start)
        assertNull("unknown names don't become the start", SavedFilters().startWith("Nope").startName)
    }

    @Test
    fun `stored and read back unchanged`() {
        listOf(SavedFilter("Bugs", bugs), SavedFilter("Mine", mine), SavedFilter("Default", IssueFilter()),
            SavedFilter("Unassigned", IssueFilter(assignee = PersonFilter.Nobody, milestone = MilestoneFilter.None))).forEach {
            assertEquals(it, SavedFilterCodec.decode(SavedFilterCodec.encode(it)))
        }
        assertNull(SavedFilterCodec.decode("not json"))
        assertEquals("unknown values fall back to the defaults", IssueFilter(),
            SavedFilterCodec.decode("""{"name":"Old","state":"GONE","sort":"GONE","author":"?"}""")!!.filter)
    }

    @Test
    fun `the service keeps the filters and the start filter`() {
        val service = SavedFiltersService()
        service.update { it.save("Mine", mine).save("Bugs", bugs).startWith("Bugs") }
        val copy = SavedFiltersService().apply { loadState(service.state) }
        assertEquals(service.saved, copy.saved)
        assertEquals(bugs, copy.saved.start)
    }
}
