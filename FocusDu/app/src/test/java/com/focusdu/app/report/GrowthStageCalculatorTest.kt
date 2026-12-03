package com.focusdu.app.report

import org.junit.Assert.assertEquals
import org.junit.Test

class GrowthStageCalculatorTest {

    @Test
    fun `growth stages advance at documented thresholds`() {
        assertEquals(0, GrowthStageCalculator.progress(0).stageIndex)
        assertEquals(1, GrowthStageCalculator.progress(2).stageIndex)
        assertEquals(2, GrowthStageCalculator.progress(5).stageIndex)
        assertEquals(3, GrowthStageCalculator.progress(10).stageIndex)
        assertEquals(4, GrowthStageCalculator.progress(20).stageIndex)
    }

    @Test
    fun `rounds to next stage never becomes negative`() {
        assertEquals(2, GrowthStageCalculator.progress(0).roundsToNext)
        assertEquals(3, GrowthStageCalculator.progress(2).roundsToNext)
        assertEquals(null, GrowthStageCalculator.progress(25).roundsToNext)
    }
}
