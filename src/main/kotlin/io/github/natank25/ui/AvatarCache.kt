package io.github.natank25.ui

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.ui.JBColor
import com.intellij.util.io.HttpRequests
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import javax.swing.Icon

/**
 * Round avatar icons, downloaded in the background and kept for the IDE session. [icon] returns an icon that shows
 * a grey placeholder until the image arrives, and the image from then on; `onLoaded` is called on the EDT when it
 * arrives, so the caller only has to repaint. Everyone who asked for an image is called, not just the first.
 */
@Service(Service.Level.APP)
class AvatarCache(private val scope: CoroutineScope) {
    private val images = ConcurrentHashMap<String, BufferedImage>()
    /** Callbacks of downloads in progress, by URL. */
    private val waiting = HashMap<String, MutableList<() -> Unit>>()
    /** When a URL last failed; it is tried again after [RETRY_AFTER_MS]. */
    private val failedAt = ConcurrentHashMap<String, Long>()

    /** Fetches an image's bytes; replaced in tests. */
    internal var download: suspend (String) -> ByteArray = { url -> HttpRequests.request(url).readBytes(null) }

    fun icon(url: String, size: Int, onLoaded: () -> Unit): Icon {
        val key = sizedUrl(url, size * 2) // twice the logical size, so it stays sharp on HiDPI screens
        if (!images.containsKey(key)) load(key, onLoaded)
        return AvatarIcon(key, size)
    }

    private fun load(key: String, onLoaded: () -> Unit) {
        synchronized(waiting) {
            if (images.containsKey(key)) return
            waiting[key]?.let { it += onLoaded; return }
            val failed = failedAt[key]
            if (failed != null && System.currentTimeMillis() - failed < RETRY_AFTER_MS) return
            waiting[key] = mutableListOf(onLoaded)
        }
        scope.launch(Dispatchers.IO) {
            val image = try {
                ImageIO.read(ByteArrayInputStream(download(key)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // IOException from the network, or anything ImageIO throws on an odd file.
                null
            }
            val callbacks = synchronized(waiting) {
                if (image != null) images[key] = image else failedAt[key] = System.currentTimeMillis()
                waiting.remove(key).orEmpty()
            }
            if (image != null) withContext(Dispatchers.EDT) { callbacks.forEach { it() } }
        }
    }

    /** Paints the image once it is there, the placeholder until then. */
    private inner class AvatarIcon(private val key: String, private val size: Int) : Icon {
        val loaded: Boolean get() = images.containsKey(key)
        override fun getIconWidth() = JBUI.scale(size)
        override fun getIconHeight() = JBUI.scale(size)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                val circle = Ellipse2D.Float(x.toFloat(), y.toFloat(), iconWidth.toFloat(), iconHeight.toFloat())
                val image = images[key]
                if (image == null) {
                    g2.color = PLACEHOLDER
                    g2.fill(circle)
                } else {
                    g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                    g2.clip(circle)
                    g2.drawImage(image, x, y, iconWidth, iconHeight, null)
                }
            } finally {
                g2.dispose()
            }
        }
    }

    internal fun isLoaded(icon: Icon) = (icon as? AvatarIcon)?.loaded == true

    private fun sizedUrl(url: String, pixels: Int) = url + (if ('?' in url) "&" else "?") + "s=$pixels"

    private companion object {
        val PLACEHOLDER = JBColor(0xDFE1E5, 0x43454A)
        const val RETRY_AFTER_MS = 60_000L
    }
}
