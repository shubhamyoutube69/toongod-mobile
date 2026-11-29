package com.toongod.mobile.reader

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure geometry and slicing planner for full-width phone webtoon strips.
 * Fits every strip edge-to-edge across the viewport width with zero side cropping and 0px seams.
 */
object StripTilePlanner {

    const val MAX_TILE_SOURCE_HEIGHT = 1200

    data class SourceSlice(
        val imageIndex: Int,
        val sliceIndex: Int,
        val srcWidth: Int,
        val srcHeight: Int,
        val srcTop: Int,
        val srcBottom: Int,
        val supportsRegionDecoder: Boolean
    ) {
        val sliceSourceHeight: Int get() = srcBottom - srcTop

        fun computeDestHeightPx(viewportWidthPx: Int): Int {
            if (srcWidth <= 0 || srcHeight <= 0 || viewportWidthPx <= 0) return 0
            val scale = viewportWidthPx.toDouble() / srcWidth.toDouble()
            val topY = (srcTop * scale).roundToInt()
            val bottomY = (srcBottom * scale).roundToInt()
            return max(1, bottomY - topY)
        }
    }

    fun sliceImage(
        imageIndex: Int,
        srcWidth: Int,
        srcHeight: Int,
        supportsRegionDecoder: Boolean,
        maxSliceHeight: Int = MAX_TILE_SOURCE_HEIGHT
    ): List<SourceSlice> {
        if (srcWidth <= 0 || srcHeight <= 0) return emptyList()
        if (!supportsRegionDecoder || srcHeight <= maxSliceHeight) {
            return listOf(
                SourceSlice(
                    imageIndex = imageIndex,
                    sliceIndex = 0,
                    srcWidth = srcWidth,
                    srcHeight = srcHeight,
                    srcTop = 0,
                    srcBottom = srcHeight,
                    supportsRegionDecoder = supportsRegionDecoder
                )
            )
        }

        val slices = mutableListOf<SourceSlice>()
        var top = 0
        var idx = 0
        while (top < srcHeight) {
            val bottom = min(srcHeight, top + maxSliceHeight)
            slices.add(
                SourceSlice(
                    imageIndex = imageIndex,
                    sliceIndex = idx,
                    srcWidth = srcWidth,
                    srcHeight = srcHeight,
                    srcTop = top,
                    srcBottom = bottom,
                    supportsRegionDecoder = true
                )
            )
            top = bottom
            idx++
        }
        return slices
    }

    fun computeInSampleSize(srcWidth: Int, destWidth: Int): Int {
        if (srcWidth <= 0 || destWidth <= 0) return 1
        var sample = 1
        while (srcWidth / (sample * 2) >= destWidth) {
            sample *= 2
        }
        return sample
    }

    fun findScrollTargetWithinImage(
        slices: List<SourceSlice>,
        imageProgress: Float,
        viewportWidthPx: Int
    ): Pair<Int, Int>? {
        if (slices.isEmpty()) return null
        val clamped = imageProgress.coerceIn(0f, 1f)
        val totalHeight = slices.sumOf { it.computeDestHeightPx(viewportWidthPx) }
        if (totalHeight <= 0) return 0 to 0

        val targetY = (clamped * totalHeight).roundToInt().coerceIn(0, max(0, totalHeight - 1))
        var runningY = 0
        slices.forEachIndexed { idx, slice ->
            val h = slice.computeDestHeightPx(viewportWidthPx)
            if (targetY < runningY + h || idx == slices.lastIndex) {
                val offsetInsideSlice = (targetY - runningY).coerceIn(0, max(0, h - 1))
                return idx to -offsetInsideSlice
            }
            runningY += h
        }
        return 0 to 0
    }
}
