package com.focusdu.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraPreviewSizingTest {

    @Test
    fun usesMaxWidthAndKeepsThreeByFourRatioWhenSpaceIsAvailable() {
        val size = CameraPreviewSizing.fit(
            availableWidthPx = 1_200,
            availableHeightPx = 2_000,
            maxWidthPx = 900,
        )

        assertEquals(CameraPreviewSize(widthPx = 900, heightPx = 1_200), size)
    }

    @Test
    fun shrinksWithAvailableWidth() {
        val size = CameraPreviewSizing.fit(
            availableWidthPx = 600,
            availableHeightPx = 2_000,
            maxWidthPx = 900,
        )

        assertEquals(CameraPreviewSize(widthPx = 600, heightPx = 800), size)
    }

    @Test
    fun shrinksWithAvailableHeightWithoutExceedingIt() {
        val size = CameraPreviewSizing.fit(
            availableWidthPx = 1_200,
            availableHeightPx = 1_000,
            maxWidthPx = 900,
        )

        assertEquals(CameraPreviewSize(widthPx = 750, heightPx = 1_000), size)
    }

    @Test
    fun returnsZeroWhenNoSpaceIsAvailable() {
        val noWidth = CameraPreviewSizing.fit(
            availableWidthPx = 0,
            availableHeightPx = 1_000,
            maxWidthPx = 900,
        )
        val noHeight = CameraPreviewSizing.fit(
            availableWidthPx = 1_200,
            availableHeightPx = 0,
            maxWidthPx = 900,
        )

        assertEquals(CameraPreviewSize(widthPx = 0, heightPx = 0), noWidth)
        assertEquals(CameraPreviewSize(widthPx = 0, heightPx = 0), noHeight)
    }
}
