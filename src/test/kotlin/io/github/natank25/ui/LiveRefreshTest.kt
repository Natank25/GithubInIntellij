package io.github.natank25.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LiveRefreshTest {
    private val last = Instant.parse("2026-12-17T10:00:00Z")

    @Test
    fun `due after the interval, only when shown and active, never when off`() {
        val later = last.plusSeconds(181)
        assertTrue(LiveRefresh.due(later, last, 3, showing = true, active = true))
        assertFalse("too soon", LiveRefresh.due(last.plusSeconds(170), last, 3, showing = true, active = true))
        assertFalse("hidden", LiveRefresh.due(later, last, 3, showing = false, active = true))
        assertFalse("IDE in the background", LiveRefresh.due(later, last, 3, showing = true, active = false))
        assertFalse("off", LiveRefresh.due(later, last, 0, showing = true, active = true))
    }
}
