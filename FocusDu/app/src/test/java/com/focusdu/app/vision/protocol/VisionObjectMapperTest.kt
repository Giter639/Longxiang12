package com.focusdu.app.vision.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VisionObjectMapperTest {

    @Test
    fun `pixel boxes are normalized and clipped`() {
        val item = VisionObjectMapper.fromPixelBox(
            label = "  Person ",
            score = 1.2f,
            left = -20f,
            top = 50f,
            right = 220f,
            bottom = 150f,
            inputWidth = 200,
            inputHeight = 100,
            atMs = 123L,
        )

        assertEquals("person", item!!.label)
        assertEquals(1f, item.score, 0.001f)
        assertEquals(0f, item.left, 0.001f)
        assertEquals(0.5f, item.top, 0.001f)
        assertEquals(1f, item.right, 0.001f)
        assertEquals(1f, item.bottom, 0.001f)
    }

    @Test
    fun `invalid zero area box is discarded`() {
        assertNull(
            VisionObjectMapper.fromPixelBox(
                label = "book",
                score = 0.7f,
                left = 100f,
                top = 50f,
                right = 100f,
                bottom = 80f,
                inputWidth = 200,
                inputHeight = 100,
                atMs = 1L,
            ),
        )
    }

    @Test
    fun `person and phone sort before higher scoring background objects`() {
        val sorted = VisionObjectMapper.sortForDebug(
            listOf(
                item("book", 0.99f),
                item("cell phone", 0.60f),
                item("person", 0.55f),
            ),
        )

        assertEquals(listOf("person", "cell phone", "book"), sorted.map { it.label })
    }

    @Test
    fun `horizontal mirror swaps normalized left and right edges`() {
        val mirrored = VisionObjectMapper.mirrorHorizontally(
            item("cell phone", 0.8f).copy(left = 0.2f, right = 0.35f),
        )

        assertEquals(0.65f, mirrored.left, 0.001f)
        assertEquals(0.8f, mirrored.right, 0.001f)
    }

    private fun item(label: String, score: Float) = VisionObject(
        label = label,
        score = score,
        left = 0.1f,
        top = 0.1f,
        right = 0.2f,
        bottom = 0.2f,
        atMs = 1L,
    )
}
