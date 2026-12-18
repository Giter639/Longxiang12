package com.focusdu.app.vision.identity

import com.focusdu.app.vision.identity.FacePosePairing.Face
import com.focusdu.app.vision.identity.FacePosePairing.Pose
import com.focusdu.app.vision.identity.FacePosePairing.Result
import com.focusdu.app.vision.identity.FacePosePairing.select
import org.junit.Assert.assertEquals
import org.junit.Test

class FacePosePairingTest {
    private fun face(index: Int = 0, x: Float = 0.5f) = Face(
        index, Point2(x, 0.4f), Point2(x - 0.1f, 0.38f), Point2(x + 0.1f, 0.38f), 0.2f, 0.25f,
    )

    private fun pose(index: Int = 0, x: Float = 0.5f, edit: MutableList<KeyPoint>.() -> Unit = {}): Pose {
        val points = MutableList(33) { KeyPoint(0f, 0f, 0f) }
        points[0] = KeyPoint(x, 0.4f)
        points[7] = KeyPoint(x + 0.1f, 0.38f)
        points[8] = KeyPoint(x - 0.1f, 0.38f)
        points[11] = KeyPoint(x + 0.24f, 0.58f)
        points[12] = KeyPoint(x - 0.24f, 0.58f)
        return Pose(index, points.apply(edit))
    }

    private fun pair(candidate: Pose, target: Face = face()) = select(target.index, listOf(target), listOf(candidate))

    @Test
    fun `preserves detector ids across order changes and crossed face and pose indices`() {
        val faces = listOf(face(1, 0.3f), face(0, 0.7f))
        val poses = listOf(pose(1, 0.7f), pose(0, 0.3f))
        for (order in listOf(poses, poses.reversed())) {
            assertEquals(Result(PairStatus.MATCHED, 0), select(1, faces, order))
            assertEquals(Result(PairStatus.MATCHED, 1), select(0, faces, order))
        }
    }

    @Test
    fun `one good ear is sufficient at side angle`() {
        val side = pose {
            this[8] = KeyPoint(0.9f, 0.9f, 0.1f)
            this[11] = KeyPoint(0.8f, 0.6f)
            this[12] = KeyPoint(0.44f, 0.58f)
        }
        assertEquals(Result(PairStatus.MATCHED, 0), pair(side))
    }

    @Test
    fun `shoulders projected outside the image are still usable in close up`() {
        val large = Face(1, Point2(0.5f, 0.4f), Point2(0.25f, 0.38f), Point2(0.75f, 0.38f), 0.5f, 0.6f)
        val near = pose {
            this[7] = KeyPoint(0.75f, 0.38f)
            this[8] = KeyPoint(0.25f, 0.38f)
            this[11] = KeyPoint(1.1f, 0.86f)
            this[12] = KeyPoint(-0.1f, 0.86f)
        }
        assertEquals(Result(PairStatus.MATCHED, 0), pair(near, large))
    }

    @Test
    fun `occluded ears require a closer nose for shoulder-only posture`() {
        fun covered(x: Float) = pose {
            this[0] = KeyPoint(x, 0.4f)
            this[7] = this[7].copy(confidence = 0f)
            this[8] = this[8].copy(confidence = 0f)
        }
        assertEquals(Result(PairStatus.MATCHED, 0), pair(covered(0.51f)))
        assertEquals(Result(PairStatus.INSUFFICIENT), pair(covered(0.55f)))
    }

    @Test
    fun `nose ears and shoulders can each veto a mismatched pose`() {
        val conflict = Result(PairStatus.CONFLICT)
        assertEquals(conflict, pair(pose { this[0] = KeyPoint(0.7f, 0.4f) }))
        assertEquals(conflict, pair(pose { this[7] = this[8] }))
        assertEquals(conflict, pair(pose {
            this[11] = KeyPoint(1f, 0.58f)
            this[12] = KeyPoint(0.6f, 0.58f)
        }))
        assertEquals(conflict, pair(pose {
            this[11] = KeyPoint(0.74f, 0.18f)
            this[12] = KeyPoint(0.26f, 0.18f)
        }))
    }

    @Test
    fun `several marginal discrepancies together are not a reliable pair`() {
        val marginal = pose(x = 0.56f) {
            this[7] = KeyPoint(0.69f, 0.38f)
            this[8] = KeyPoint(0.49f, 0.38f)
            this[11] = KeyPoint(0.9f, 0.58f)
            this[12] = KeyPoint(0.42f, 0.58f)
        }
        assertEquals(Result(PairStatus.CONFLICT), pair(marginal))
    }

    @Test
    fun `one face cannot claim either of two almost identical poses`() {
        val poses = listOf(pose(0), pose(1, 0.51f))
        assertEquals(Result(PairStatus.AMBIGUOUS), select(0, listOf(face()), poses))
        assertEquals(Result(PairStatus.AMBIGUOUS), select(0, listOf(face()), poses.reversed()))
    }

    @Test
    fun `one pose cannot be claimed by two nearby faces`() {
        val faces = listOf(face(0), face(1, 0.51f))
        assertEquals(Result(PairStatus.AMBIGUOUS), select(0, faces, listOf(pose())))
        assertEquals(Result(PairStatus.AMBIGUOUS), select(1, faces, listOf(pose())))
    }

    @Test
    fun `only the mutual best match wins when another face is plausible`() {
        val faces = listOf(face(0), face(1, 0.55f))
        val poses = listOf(pose(0, 0.55f))
        assertEquals(Result(PairStatus.AMBIGUOUS), select(0, faces, poses))
        assertEquals(Result(PairStatus.MATCHED, 0), select(1, faces, poses))
    }

    @Test
    fun `missing invalid and weak data never yield a pose id`() {
        assertEquals(Result(PairStatus.NO_FACE), select(null, listOf(face()), listOf(pose())))
        assertEquals(Result(PairStatus.NO_FACE), select(1, listOf(face()), listOf(pose())))
        assertEquals(Result(PairStatus.NO_POSE), select(0, listOf(face()), emptyList()))
        val insufficient = Result(PairStatus.INSUFFICIENT)
        assertEquals(insufficient, pair(Pose(0, emptyList())))
        assertEquals(insufficient, pair(pose(), face().copy(width = 0f)))
        assertEquals(insufficient, pair(pose(), face().copy(height = Float.NaN)))
        assertEquals(insufficient, pair(pose { this[0] = this[0].copy(confidence = 0.1f) }))
        assertEquals(insufficient, pair(pose { this[11] = this[11].copy(x = Float.NaN) }))
        assertEquals(insufficient, pair(pose { this[12] = this[12].copy(confidence = 0.1f) }))
    }
}
