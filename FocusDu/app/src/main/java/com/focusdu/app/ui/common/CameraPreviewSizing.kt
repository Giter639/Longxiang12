package com.focusdu.app.ui.common

import kotlin.math.roundToInt

data class CameraPreviewSize(
    val widthPx: Int,
    val heightPx: Int,
)

/**
 * Fits the shared 3:4 camera preview inside both the available width and height.
 */
object CameraPreviewSizing {

    fun fit(
        availableWidthPx: Int,
        availableHeightPx: Int?,
        maxWidthPx: Int,
    ): CameraPreviewSize {
        val widthLimit = minOf(availableWidthPx, maxWidthPx).coerceAtLeast(0)
        val heightLimitedWidth = when {
            availableHeightPx == null -> widthLimit
            availableHeightPx <= 0 -> 0
            else -> (availableHeightPx.toLong() * ASPECT_WIDTH / ASPECT_HEIGHT)
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()
        }
        val width = minOf(widthLimit, heightLimitedWidth).coerceAtLeast(0)
        val height = (width.toFloat() * ASPECT_HEIGHT / ASPECT_WIDTH).roundToInt()
        return CameraPreviewSize(width, height)
    }

    private const val ASPECT_WIDTH = 3
    private const val ASPECT_HEIGHT = 4
}
