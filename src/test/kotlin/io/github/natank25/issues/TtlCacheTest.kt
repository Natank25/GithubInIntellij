package io.github.natank25.issues

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration.Companion.minutes

class TtlCacheTest {
    private var now = 0L
    private val cache = TtlCache<String, Int>(5.minutes) { now }
    private var loads = 0
    private suspend fun get() = cache.getOrLoad("k") { ++loads }

    @Test
    fun `serves cached value until it expires`() = runBlocking {
        assertEquals(1, get())
        now += 4.minutes.inWholeMilliseconds
        assertEquals(1, get())
        now += 1.minutes.inWholeMilliseconds
        assertEquals(2, get())
    }

    @Test
    fun `invalidate forces a reload`() = runBlocking {
        get()
        cache.invalidate("k")
        assertEquals(2, get())
    }
}
