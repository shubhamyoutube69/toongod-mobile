package com.toongod.mobile.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class StripTilePlannerTest {

    @Test
    fun `slices 8500px strip seamlessly to exact phone viewport width with zero gaps`() {
        val slices = StripTilePlanner.sliceImage(
            imageIndex = 0,
            srcWidth = 720,
            srcHeight = 8500,
            supportsRegionDecoder = true
        )

        assertTrue(slices.size >= 7)
        assertEquals(0, slices.first().srcTop)
        assertEquals(8500, slices.last().srcBottom)

        for (i in 0 until slices.lastIndex) {
            assertEquals(slices[i].srcBottom, slices[i + 1].srcTop)
            assertTrue(slices[i].sliceSourceHeight <= StripTilePlanner.MAX_TILE_SOURCE_HEIGHT)
        }

        val phoneWidth = 1080
        val expectedHeight = (8500.0 * phoneWidth / 720.0).roundToInt()
        val totalDestHeight = slices.sumOf { it.computeDestHeightPx(phoneWidth) }
        assertEquals(expectedHeight, totalDestHeight)
    }

    @Test
    fun `non region decodable image stays single slice`() {
        val slices = StripTilePlanner.sliceImage(
            imageIndex = 2,
            srcWidth = 720,
            srcHeight = 3000,
            supportsRegionDecoder = false
        )
        assertEquals(1, slices.size)
        assertEquals(0, slices[0].srcTop)
        assertEquals(3000, slices[0].srcBottom)
    }

    @Test
    fun `findScrollTargetWithinImage locates midpoint slice accurately`() {
        val slices = StripTilePlanner.sliceImage(
            imageIndex = 1,
            srcWidth = 720,
            srcHeight = 4800,
            supportsRegionDecoder = true
        )
        val target = StripTilePlanner.findScrollTargetWithinImage(slices, 0.5f, 1080)
        assertNotNull(target)
        assertEquals(2, target!!.first)
        assertEquals(0, target.second)
    }
}
