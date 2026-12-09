package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Test

class TrailerVideoPolicyTest {

    @Test
    fun `expanded card at density 2 caps 1080p to 480p`() {
        // 189dp poster card at density 2 => 378px tall surface.
        assertEquals(480, TrailerVideoPolicy.previewHeightForSurface(378, Int.MAX_VALUE))
    }

    @Test
    fun `card cap stays below the 4K device cap`() {
        assertEquals(480, TrailerVideoPolicy.previewHeightForSurface(378, 2160))
    }

    @Test
    fun `hero on a 1080p screen runs at 1080p, not 4K`() {
        assertEquals(1080, TrailerVideoPolicy.previewHeightForSurface(1080, Int.MAX_VALUE))
    }

    @Test
    fun `hero on a 4K screen may use 4K when allowed`() {
        assertEquals(2160, TrailerVideoPolicy.previewHeightForSurface(2160, Int.MAX_VALUE))
    }

    @Test
    fun `4K surface is still capped when the 4K setting is off`() {
        assertEquals(1080, TrailerVideoPolicy.previewHeightForSurface(2160, 1080))
    }

    @Test
    fun `surface below the floor keeps 360p rather than dropping to a thumbnail`() {
        assertEquals(360, TrailerVideoPolicy.previewHeightForSurface(120, Int.MAX_VALUE))
    }

    @Test
    fun `odd surface sizes round up to the next standard stream height`() {
        assertEquals(720, TrailerVideoPolicy.previewHeightForSurface(700, Int.MAX_VALUE))
    }
}
