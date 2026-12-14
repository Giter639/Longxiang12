package com.focusdu.app.hybrid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HybridTemporalModelTest {

    @Test
    fun `android tree evaluator matches exported python reference`() {
        val asset = File("src/main/assets/${HybridTemporalModel.DEFAULT_ASSET}")
        assertTrue("missing ${asset.absolutePath}", asset.exists())
        val model = HybridTemporalModel.parse(asset.readText(Charsets.UTF_8))
        val prediction = model.predict(FloatArray(76))
        assertNotNull(prediction)
        assertEquals("away", prediction!!.label)
        assertEquals(0.9524644f, prediction.confidence, 0.0001f)
        assertEquals(0.9524644f, prediction.probability("away"), 0.0001f)
        assertEquals(0.0005646f, prediction.probability("head_down"), 0.0001f)
        assertEquals(3, model.metadata.participantCount)
        assertEquals("shadow-prototype", model.metadata.status)
        assertTrue(model.metadata.causalWindow)
    }
}
