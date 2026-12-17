package io.github.natank25.ui

import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO

class AvatarCacheTest : BasePlatformTestCase() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun tearDown() {
        try {
            scope.cancel()
        } finally {
            super.tearDown()
        }
    }

    private fun png(): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            TimeUnit.MILLISECONDS.sleep(10)
        }
    }

    fun testEveryoneWaitingForAnAvatarIsCalledAndTheirIconsShowIt() {
        val cache = AvatarCache(scope)
        val release = CompletableDeferred<Unit>()
        val downloads = CopyOnWriteArrayList<String>()
        cache.download = { url -> downloads += url; release.await(); png() }
        val called = CopyOnWriteArrayList<String>()
        // The same author in the sidebar and in two comments, asked for before the image arrives.
        val icons = listOf("sidebar", "comment 1", "comment 2").map { who -> cache.icon("https://a.invalid/u/1?v=4", 20) { called += who } }
        assertFalse(icons.any(cache::isLoaded))
        release.complete(Unit)
        waitFor { called.size == 3 }
        assertEquals(listOf("https://a.invalid/u/1?v=4&s=40"), downloads)
        // The icons already handed out show the image now: a repaint is enough.
        assertTrue(icons.all(cache::isLoaded))
        assertTrue(cache.isLoaded(cache.icon("https://a.invalid/u/1?v=4", 20) {}))
    }

    fun testAFailedDownloadKeepsThePlaceholderAndIsNotRetriedAtOnce() {
        val cache = AvatarCache(scope)
        var attempts = 0
        cache.download = { attempts++; throw IOException("offline") }
        val icon = cache.icon("https://a.invalid/u/2", 20) {}
        waitFor { attempts == 1 }
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        cache.icon("https://a.invalid/u/2", 20) {}
        TimeUnit.MILLISECONDS.sleep(100)
        assertEquals(1, attempts)
        assertFalse(cache.isLoaded(icon))
        // Not an image at all: no exception escapes.
        cache.download = { byteArrayOf(1, 2, 3) }
        cache.icon("https://a.invalid/u/3", 20) {}
    }
}
