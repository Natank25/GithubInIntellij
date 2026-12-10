package io.github.natank25.ui

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import io.github.natank25.api.model.Label
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import javax.swing.JComponent

/** Paints GitHub labels as small rounded chips in their own colors. Shows at most [maxChips], then "+N". */
class LabelChips(private val maxChips: Int = 3) : JComponent() {
    var labels: List<Label> = emptyList()
        set(value) {
            field = value
            revalidate()
            repaint()
        }

    private val chipFont: Font get() = JBUI.Fonts.smallFont()
    private val gap get() = JBUI.scale(4)
    private val padX get() = JBUI.scale(6)
    private val padY get() = JBUI.scale(1)

    private fun texts(): List<String> {
        val shown = labels.take(maxChips).map { it.name }
        val hidden = labels.size - shown.size
        return if (hidden > 0) shown + "+$hidden" else shown
    }

    override fun getPreferredSize(): Dimension {
        val fm = getFontMetrics(chipFont)
        val texts = texts()
        if (texts.isEmpty()) return Dimension(0, 0)
        val width = texts.sumOf { fm.stringWidth(it) + 2 * padX } + gap * (texts.size - 1)
        return Dimension(width, fm.height + 2 * padY)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create() as Graphics2D
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g2.font = chipFont
            val fm = g2.fontMetrics
            val chipHeight = fm.height + 2 * padY
            val y = (height - chipHeight) / 2
            var x = 0
            val shown = labels.take(maxChips)
            texts().forEachIndexed { index, text ->
                val width = fm.stringWidth(text) + 2 * padX
                val background = shown.getOrNull(index)?.let { parseColor(it.color) } ?: UIUtil.getLabelDisabledForeground()
                g2.color = background
                g2.fillRoundRect(x, y, width, chipHeight, chipHeight, chipHeight)
                g2.color = textColorOn(background)
                g2.drawString(text, x + padX, y + padY + fm.ascent)
                x += width + gap
            }
        } finally {
            g2.dispose()
        }
    }

    companion object {
        internal fun parseColor(hex: String): Color? =
            hex.removePrefix("#").takeIf { it.length == 6 }?.toIntOrNull(16)?.let(::Color)

        /** Black or white, whichever reads better on [background] (relative luminance, as GitHub does). */
        internal fun textColorOn(background: Color): Color {
            fun channel(c: Int): Double = (c / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
            val luminance = 0.2126 * channel(background.red) + 0.7152 * channel(background.green) + 0.0722 * channel(background.blue)
            return if (luminance > 0.4) Color.BLACK else Color.WHITE
        }
    }
}
