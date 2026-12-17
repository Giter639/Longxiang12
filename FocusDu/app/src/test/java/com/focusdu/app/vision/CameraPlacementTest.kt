package com.focusdu.app.vision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPlacementTest {

    @Test
    fun resolvesPlacementAndMapsLegacySceneValuesToFront() {
        assertEquals(CameraPlacement.FRONT, CameraPlacement.fromStorage("front"))
        assertEquals(CameraPlacement.LEFT, CameraPlacement.fromStorage("left"))
        assertEquals(CameraPlacement.RIGHT, CameraPlacement.fromStorage("right"))
        assertEquals(CameraPlacement.FRONT, CameraPlacement.fromStorage("desk"))
        assertEquals(CameraPlacement.FRONT, CameraPlacement.fromStorage("bed"))
        assertEquals(CameraPlacement.FRONT, CameraPlacement.fromStorage("study_room"))
        assertEquals(CameraPlacement.FRONT, CameraPlacement.fromStorage(null))
        assertFalse(CameraPlacement.FRONT.usesSideView)
        assertTrue(CameraPlacement.LEFT.usesSideView)
        assertTrue(CameraPlacement.RIGHT.usesSideView)
    }
}
