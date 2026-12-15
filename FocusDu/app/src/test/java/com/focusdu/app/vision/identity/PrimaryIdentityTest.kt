package com.focusdu.app.vision.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PrimaryIdentityTest {
    @Test
    fun `face alignment recovers a known similarity transform`() {
        val target = listOf(
            Point2(38f, 52f),
            Point2(74f, 51f),
            Point2(56f, 72f),
            Point2(42f, 92f),
            Point2(71f, 92f),
        )
        val a = 0.5f
        val b = 0.1f
        val tx = 10f
        val ty = 20f
        val norm = a * a + b * b
        val source = target.map { point ->
            val dx = point.x - tx
            val dy = point.y - ty
            Point2((a * dx + b * dy) / norm, (-b * dx + a * dy) / norm)
        }

        val transform = FaceAlignment.similarityTransform(source, target)

        assertNotNull(transform)
        assertEquals(a, transform!!.a, 1e-4f)
        assertEquals(b, transform.b, 1e-4f)
        assertEquals(tx, transform.tx, 1e-4f)
        assertEquals(ty, transform.ty, 1e-4f)
        target.zip(source).forEach { (wanted, original) ->
            val mapped = transform.map(original)
            assertEquals(wanted.x, mapped.x, 1e-3f)
            assertEquals(wanted.y, mapped.y, 1e-3f)
        }
    }

    @Test
    fun `body anchor returns a bounded portrait crop around shoulders`() {
        val landmarks = MutableList(25) { KeyPoint(0.5f, 0.5f, 0.9f) }
        landmarks[11] = KeyPoint(0.40f, 0.50f, 0.9f)
        landmarks[12] = KeyPoint(0.60f, 0.50f, 0.9f)

        val anchor = BodyAnchorMapper.measure(landmarks, imageWidth = 640, imageHeight = 480)

        assertNotNull(anchor)
        assertTrue(anchor!!.width in 0f..1f)
        assertTrue(anchor.height in 0f..1f)
        val pixelAspect = (anchor.height * 480f) / (anchor.width * 640f)
        assertTrue(abs(pixelAspect - 2f) < 1e-3f)
        landmarks[11] = landmarks[11].copy(confidence = 0.1f)
        assertNull(BodyAnchorMapper.measure(landmarks, 640, 480))
    }

    @Test
    fun `identity codec round trips local templates`() {
        val faceEmbedding = FloatArray(PrimaryIdentityMath.FACE_DIM) { index -> (index + 1) / 128f }
        val bodyEmbedding = FloatArray(PrimaryIdentityMath.BODY_DIM) { index -> (index % 17) / 17f }
        val profile = PrimaryIdentityProfile(
            faceCenterX = 0.48f,
            faceCenterY = 0.42f,
            faceScale = 0.21f,
            faceEmbedding = PrimaryIdentityMath.l2Normalize(faceEmbedding),
            bodyAnchor = BodyAnchor(0.5f, 0.58f, 0.30f, 0.80f),
            bodyEmbedding = PrimaryIdentityMath.l2Normalize(bodyEmbedding),
            sampleCount = 12,
        )

        val decoded = PrimaryIdentityCodec.decode(PrimaryIdentityCodec.encode(profile))

        assertNotNull(decoded)
        assertEquals(profile.faceCenterX, decoded!!.faceCenterX, 1e-5f)
        assertEquals(profile.faceScale, decoded.faceScale, 1e-5f)
        assertEquals(profile.bodyAnchor, decoded.bodyAnchor)
        assertTrue(profile.faceEmbedding.contentEquals(decoded.faceEmbedding))
        assertTrue(profile.bodyEmbedding!!.contentEquals(decoded.bodyEmbedding!!))
    }

    @Test
    fun `accumulator builds an averaged template and detects multiple people`() {
        val accumulator = PrimaryIdentityAccumulator()
        val face = FloatArray(PrimaryIdentityMath.FACE_DIM) { 1f }
        val body = FloatArray(PrimaryIdentityMath.BODY_DIM) { 1f }
        repeat(3) { index ->
            accumulator.add(
                PrimaryIdentityObservation(
                    tsMs = index.toLong(),
                    faceCenterX = 0.5f,
                    faceCenterY = 0.4f,
                    faceScale = 0.2f,
                    faceEmbedding = face,
                    bodyAnchor = BodyAnchor(0.5f, 0.6f, 0.3f, 0.8f),
                    bodyEmbedding = body,
                    personCount = 1,
                    objectsAtMs = index.toLong(),
                ),
            )
        }

        val profile = accumulator.buildProfile()
        assertNotNull(profile)
        assertEquals(3, profile!!.sampleCount)
        assertEquals(1f, PrimaryIdentityMath.cosineSimilarity(face, profile.faceEmbedding), 1e-4f)
        assertFalse(accumulator.hasMultiplePeopleDetections())

        accumulator.add(PrimaryIdentityObservation(tsMs = 10L, personCount = 2, objectsAtMs = 10L))
        assertTrue(accumulator.hasMultiplePeopleDetections())
    }

    @Test
    fun `gate accepts matching primary and rejects background geometry or identity`() {
        val face = FloatArray(PrimaryIdentityMath.FACE_DIM) { index -> if (index == 0) 1f else 0f }
        val otherFace = FloatArray(PrimaryIdentityMath.FACE_DIM) { index -> if (index == 1) 1f else 0f }
        val body = FloatArray(PrimaryIdentityMath.BODY_DIM) { index -> if (index == 0) 1f else 0f }
        val profile = PrimaryIdentityProfile(
            faceCenterX = 0.5f,
            faceCenterY = 0.4f,
            faceScale = 0.2f,
            faceEmbedding = face,
            bodyAnchor = BodyAnchor(0.5f, 0.6f, 0.3f, 0.8f),
            bodyEmbedding = body,
        )
        val primary = PrimaryIdentityObservation(
            tsMs = 1L,
            faceCenterX = 0.51f,
            faceCenterY = 0.41f,
            faceScale = 0.21f,
            faceEmbedding = face,
            bodyAnchor = BodyAnchor(0.5f, 0.6f, 0.3f, 0.8f),
            bodyEmbedding = body,
        )
        val differentPerson = primary.copy(faceEmbedding = otherFace)
        val farAway = primary.copy(faceCenterX = 0.9f)

        assertEquals(PrimaryIdentityGate.Match.MATCH, PrimaryIdentityGate.matchFace(profile, primary).first)
        assertEquals(PrimaryIdentityGate.Match.MISMATCH, PrimaryIdentityGate.matchFace(profile, differentPerson).first)
        assertEquals(PrimaryIdentityGate.Match.MISMATCH, PrimaryIdentityGate.matchFace(profile, farAway).first)
        assertEquals(PrimaryIdentityGate.Match.MATCH, PrimaryIdentityGate.matchBody(profile, primary).first)
        assertFalse(
            PrimaryIdentityGate.bodyGeometryMatches(
                profile.bodyAnchor!!,
                BodyAnchor(0.9f, 0.9f, 0.1f, 0.3f),
            ),
        )
    }
}
