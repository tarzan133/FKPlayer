package com.fk.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTest {
    @Test fun `le flou garde une image unie`() {
        val px = IntArray(20 * 10) { 0xFF336699.toInt() }
        Glass.boxBlur(px, 20, 10, 3)
        assertArrayEquals(IntArray(200) { 0xFF336699.toInt() }, px)
    }

    @Test fun `le flou etale un point sans sortir du rayon`() {
        val w = 15; val px = IntArray(w * w) { 0xFF000000.toInt() }
        px[7 * w + 7] = 0xFFFFFFFF.toInt()
        Glass.boxBlur(px, w, w, 1)
        assertTrue(px[6 * w + 6] and 255 > 0)
        assertEquals(px[6 * w + 6], px[8 * w + 8])
        assertEquals(0xFF000000.toInt(), px[7 * w + 9])
    }
}
