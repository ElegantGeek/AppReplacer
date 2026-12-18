package com.appreplacer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkOverlayStyleTest {

    @Test
    fun fixedDefaultIsAccentAndPlain() {
        val off = MarkOverlayStyle.fixedWord(false)
        assertEquals(WordTone.ACCENT, off.tone)
        assertFalse(off.bold)
        assertFalse(off.outlined)
        assertEquals(MarkOverlayStyle.FIXED_BG_ALPHA_OFF, off.backgroundAlpha, 1e-6f)
    }

    @Test
    fun selectedFixedDiffersFromDefault() {
        val off = MarkOverlayStyle.fixedWord(false)
        val on = MarkOverlayStyle.fixedWord(true)

        assertTrue(on.bold)
        assertTrue(on.outlined)
        assertTrue(on.backgroundAlpha > off.backgroundAlpha)
        assertNotEquals(off, on)
    }

    @Test
    fun scrollableItemsNeverTakeAccent() {
        assertEquals(WordTone.NEUTRAL, MarkOverlayStyle.scrollWordTone(false))
        assertEquals(WordTone.NEUTRAL, MarkOverlayStyle.scrollWordTone(true))
    }
}
