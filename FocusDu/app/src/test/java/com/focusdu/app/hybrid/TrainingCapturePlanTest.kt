package com.focusdu.app.hybrid

import com.focusdu.app.vision.protocol.TrainingRawFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingCapturePlanTest {

    @Test
    fun `scenario rounds are selectable and default to two`() {
        assertEquals(7, TrainingScenario.entries.size)
        assertEquals(7, TrainingScenario.entries.map { it.id }.toSet().size)
        assertEquals(2, TrainingCapturePlan.DEFAULT_ROUNDS)
        assertEquals(10, TrainingCapturePlan.MAX_ROUNDS)
        assertEquals(111_000L, TrainingCapturePlan.roundDurationMs)
        assertEquals(222_000L, TrainingCapturePlan.totalDurationMs(2))
        assertEquals(333_000L, TrainingCapturePlan.totalDurationMs(3))
        assertEquals(
            TrainingCaptureStep.CALIBRATION,
            TrainingCapturePlan.progressAt(0L)!!.step,
        )
        assertEquals(
            TrainingCaptureStep.NORMAL,
            TrainingCapturePlan.progressAt(5_000L)!!.step,
        )
        assertEquals(
            TrainingCaptureStep.HEAD_DOWN,
            TrainingCapturePlan.progressAt(30_000L)!!.step,
        )
        assertEquals(2, TrainingCapturePlan.progressAt(111_000L, 2)!!.round)
        assertEquals(3, TrainingCapturePlan.progressAt(222_000L, 3)!!.round)
        assertEquals(
            TrainingCaptureStep.RETURN,
            TrainingCapturePlan.progressAt(107_000L, 2)!!.step,
        )
        assertNull(TrainingCapturePlan.progressAt(222_000L, 2))
        assertNull(TrainingCapturePlan.progressAt(333_000L, 3))
    }

    @Test
    fun `labels switch on exact script boundaries`() {
        assertEquals("calibration", TrainingCapturePlan.labelAt(4_999L))
        assertEquals("normal", TrainingCapturePlan.labelAt(5_000L))
        assertEquals("head_down", TrainingCapturePlan.labelAt(30_000L))
        assertEquals("distracted_left", TrainingCapturePlan.labelAt(50_000L))
        assertEquals("distracted_right", TrainingCapturePlan.labelAt(62_000L))
        assertEquals("drowsy", TrainingCapturePlan.labelAt(74_000L))
        assertEquals("away", TrainingCapturePlan.labelAt(86_000L))
        assertEquals("normal", TrainingCapturePlan.labelAt(96_000L))
    }

    @Test
    fun `csv encoder emits training script header and one complete row`() {
        val encoded = TrainingCsvEncoder.encode(
            listOf(
                TrainingCaptureRow(
                    round = 1,
                    tsSec = 12.3456,
                    label = "head_down",
                    features = TrainingRawFeatures(
                        28f, 3f, 0.3f, 0.5f, 0.45f, 0.9f, 0.1f, 0.2f,
                        1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 128f, 110f,
                    ),
                ),
            ),
        )
        val lines = encoded.trim().lines()
        assertEquals(TrainingCsvEncoder.HEADER, lines[0])
        assertTrue(lines[1].startsWith("round1,12.3456,head_down,28.000000,3.000000"))
        assertEquals(22, lines[1].split(',').size)
    }
}
