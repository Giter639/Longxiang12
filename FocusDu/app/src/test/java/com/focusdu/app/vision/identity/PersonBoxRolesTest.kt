package com.focusdu.app.vision.identity

import com.focusdu.app.vision.protocol.PersonRole
import com.focusdu.app.vision.protocol.VisionObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PersonBoxRolesTest {
    private val left = VisionObject("person", .99f, 0f, 0f, .48f, 1f, 10L)
    private val right = left.copy(left = .5f, right = 1f, score = .65f)
    private val phone = left.copy(label = "cell phone")
    private val nose = Point2(.75f, .2f)
    private val both = IdentityFilterTelemetry(enabled = true, faceAccepted = true, bodyAccepted = true,
        faceId = 1, poseId = 2, pairing = PairStatus.MATCHED, state = PrimaryIdentityStates.PRIMARY_LOCKED)
    private val pose = List(13) { KeyPoint(if (it == 11) .61f else .89f, .5f) }

    @Test fun lowerScoringPersonIsPrimaryAndPhoneIsUntouched() {
        val boxes = PersonBoxRoles.assign(listOf(left, phone, right), both, nose, pose, listOf(Point2(.2f, .3f)))
        assertEquals(listOf(1, null, 2), boxes.map { it.personId })
        assertSame(phone, boxes[1])
        assertEquals(PersonRole.BACKGROUND, boxes.first().role)
        assertEquals(PersonRole.PRIMARY, boxes.last().role)
    }

    @Test fun overlappingBoxesAndMultipleFacesRemainPending() {
        val boxes = PersonBoxRoles.assign(listOf(right, right.copy(left = .4f)), both, nose, pose, emptyList())
        assertEquals(listOf(PersonRole.PENDING, PersonRole.PENDING), boxes.map { it.role })
        val merged = PersonBoxRoles.assign(listOf(right), both, nose, pose, listOf(Point2(.6f, .3f)))
        assertEquals(PersonRole.PENDING, merged.single().role)
    }

    @Test fun conflictOrMissingIdentityNeverProducesGreen() {
        for (state in listOf(both.copy(pairing = PairStatus.CONFLICT), both.copy(bodyAccepted = false),
            both.copy(enabled = false), both.copy(pairing = PairStatus.AMBIGUOUS))) {
            val boxes = PersonBoxRoles.assign(listOf(right), state, nose, pose, emptyList())
            assertEquals(PersonRole.PENDING, boxes.single().role)
        }
    }

    @Test fun pendingStateFreezesAllPeopleAsPending() {
        val pending = both.copy(state = PrimaryIdentityStates.PENDING)
        val boxes = PersonBoxRoles.assign(listOf(left, right), pending, nose, pose, emptyList())
        assertEquals(listOf(PersonRole.PENDING, PersonRole.PENDING), boxes.map { it.role })
        val noEvidence = both.copy(state = PrimaryIdentityStates.NO_EVIDENCE)
        assertEquals(
            PersonRole.PENDING,
            PersonBoxRoles.assign(listOf(right), noEvidence, nose, pose, emptyList()).single().role,
        )
    }

    @Test fun acceptedSingleStreamNeedsSpatialEvidence() {
        val face = both.copy(bodyAccepted = false, pairing = PairStatus.NO_POSE)
        val body = both.copy(faceAccepted = false, pairing = PairStatus.NO_FACE)
        assertEquals(PersonRole.PRIMARY, PersonBoxRoles.assign(listOf(right), face, nose, emptyList(), emptyList()).single().role)
        assertEquals(PersonRole.PRIMARY, PersonBoxRoles.assign(listOf(right), body, null, pose, emptyList()).single().role)
        assertEquals(PersonRole.PENDING, PersonBoxRoles.assign(listOf(left), body, null, pose, emptyList()).single().role)
    }
}
