package com.focusdu.app.vision.identity

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class IdentityEmbeddingExtractorInstrumentedTest {
    @Test
    fun loadsBothIdentityModelsAndReturnsNormalizedEmbeddings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val extractor = IdentityEmbeddingExtractor(context)
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(110, 130, 150))
        try {
            assertTrue(extractor.available)
            val result = extractor.extract(
                source = bitmap,
                faceTransform = SimilarityTransform(0.8f, 0f, 12f, 16f),
                bodyAnchor = BodyAnchor(0.5f, 0.6f, 0.3f, 0.8f),
            )
            assertNotNull(result.face)
            assertNotNull(result.body)
            assertEquals(PrimaryIdentityMath.FACE_DIM, result.face!!.size)
            assertEquals(PrimaryIdentityMath.BODY_DIM, result.body!!.size)
            assertTrue(abs(norm(result.face!!) - 1f) < 1e-3f)
            assertTrue(abs(norm(result.body!!) - 1f) < 1e-3f)
        } finally {
            extractor.close()
            bitmap.recycle()
        }
    }

    private fun norm(values: FloatArray): Float =
        kotlin.math.sqrt(values.sumOf { (it * it).toDouble() }).toFloat()
}
