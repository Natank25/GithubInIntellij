package io.github.natank25.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.Color

class LabelChipsTest {
    @Test
    fun `parses GitHub label colors`() {
        assertEquals(Color(0xd73a4a), LabelChips.parseColor("d73a4a"))
        assertEquals(Color(0xa2eeef), LabelChips.parseColor("#a2eeef"))
        assertNull(LabelChips.parseColor("nope"))
    }

    @Test
    fun `text color contrasts with the chip`() {
        assertEquals(Color.WHITE, LabelChips.textColorOn(Color(0xd73a4a)))
        assertEquals(Color.BLACK, LabelChips.textColorOn(Color(0xa2eeef)))
        assertEquals(Color.BLACK, LabelChips.textColorOn(Color.WHITE))
        assertEquals(Color.WHITE, LabelChips.textColorOn(Color.BLACK))
    }
}
