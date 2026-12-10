package io.github.natank25.ui

import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.ui.JBColor
import com.intellij.util.io.HttpRequests
import com.intellij.util.ui.JBUI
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
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.imageio.ImageIO
import javax.swing.Icon

/**
 * Round avatar icons, downloaded in the background and kept for the IDE session. [icon] returns a grey
 * placeholder until the image arrives, then calls `onLoaded` on the EDT so the caller can repaint.
 */
@Service(Service.Level.APP)
class AvatarCache(private val scope: CoroutineScope) {
    private val images = ConcurrentHashMap<String, BufferedImage>()
    private val requested = ConcurrentHashMap.newKeySet<String>()

    fun icon(url: String, size: Int, onLoaded: () -> Unit): Icon {
        val key = sizedUrl(url, size * 2) // twice the logical size, so it stays sharp on HiDPI screens
        images[key]?.let { return CircleImageIcon(it, size) }
        // Each URL is requested once per session; a failed download keeps the placeholder.
        if (requested.add(key)) {
            scope.launch(Dispatchers.IO) {
                val image = try {
                    ImageIO.read(ByteArrayInputStream(HttpRequests.request(key).readBytes(null)))
                } catch (_: IOException) {
                    null
                }
                if (image != null) {
                    images[key] = image
                    withContext(Dispatchers.EDT) { onLoaded() }
                }
            }
        }
        return PlaceholderIcon(size)
    }

    private fun sizedUrl(url: String, pixels: Int) = url + (if ('?' in url) "&" else "?") + "s=$pixels"

    private class CircleImageIcon(private val image: BufferedImage, private val size: Int) : Icon {
        override fun getIconWidth() = JBUI.scale(size)
        override fun getIconHeight() = JBUI.scale(size)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                g2.clip(Ellipse2D.Float(x.toFloat(), y.toFloat(), iconWidth.toFloat(), iconHeight.toFloat()))
                g2.drawImage(image, x, y, iconWidth, iconHeight, null)
            } finally {
                g2.dispose()
            }
        }
    }

    private class PlaceholderIcon(private val size: Int) : Icon {
        override fun getIconWidth() = JBUI.scale(size)
        override fun getIconHeight() = JBUI.scale(size)
        override fun paintIcon(c: Component?, g: Graphics, x: Int, y: Int) {
            val g2 = g.create() as Graphics2D
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                g2.color = PLACEHOLDER
                g2.fill(Ellipse2D.Float(x.toFloat(), y.toFloat(), iconWidth.toFloat(), iconHeight.toFloat()))
            } finally {
                g2.dispose()
            }
        }
    }

    private companion object {
        val PLACEHOLDER = JBColor(0xDFE1E5, 0x43454A)
    }
}
