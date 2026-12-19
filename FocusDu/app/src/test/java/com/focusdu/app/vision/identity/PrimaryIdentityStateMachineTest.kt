package com.focusdu.app.vision.identity

import org.junit.Assert.assertEquals
import org.junit.Test

class PrimaryIdentityStateMachineTest {

    private fun candidate(
        index: Int,
        tier: IdentityEvidenceTier,
        similarity: Float?,
    ) = PrimaryIdentityStateMachine.Candidate(
        index = index,
        tier = tier,
        faceSimilarity = similarity,
        anchorOk = true,
    )

    @Test
    fun `single face candidate locks after three frames`() {
        val machine = PrimaryIdentityStateMachine()

        assertEquals(
            PrimaryIdentityStates.PENDING,
            machine.update(0L, listOf(candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.8f))).state,
        )
        machine.update(500L, listOf(candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.8f)))
        val verdict = machine.update(1_000L, listOf(candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.8f)))

        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, verdict.state)
        assertEquals(0, verdict.primaryIndex)
        assertEquals("face_match", verdict.reason)
    }

    @Test
    fun `two similar faces stay pending and report ambiguous after three seconds`() {
        val machine = PrimaryIdentityStateMachine()
        val pair = listOf(
            candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.70f),
            candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.68f),
        )

        repeat(3) { frame -> machine.update(frame * 500L, pair) }
        val pending = machine.update(1_500L, pair)
        assertEquals(PrimaryIdentityStates.PENDING, pending.state)

        val timeout = machine.update(4_000L, pair)
        assertEquals(PrimaryIdentityStates.PENDING, timeout.state)
        assertEquals("ambiguous_multi", timeout.reason)
        assertEquals(0.02f, timeout.margin!!, 0.001f)
    }

    @Test
    fun `two faces with clear margin lock the leader`() {
        val machine = PrimaryIdentityStateMachine()
        val pair = listOf(
            candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.82f),
            candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.60f),
        )

        machine.update(0L, pair)
        machine.update(500L, pair)
        val verdict = machine.update(1_000L, pair)

        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, verdict.state)
        assertEquals(0, verdict.primaryIndex)
        assertEquals(0.22f, verdict.margin!!, 0.001f)
    }

    @Test
    fun `face mismatch never upgrades even with body evidence`() {
        val machine = PrimaryIdentityStateMachine()
        val background = listOf(candidate(0, IdentityEvidenceTier.BACKGROUND, 0.10f))

        repeat(4) { frame -> machine.update(frame * 500L, background) }
        val verdict = machine.update(2_000L, background)

        assertEquals(PrimaryIdentityStates.NO_EVIDENCE, verdict.state)
        assertEquals(null, verdict.primaryIndex)
    }

    @Test
    fun `body rescue maintains presence but never locks identity`() {
        val machine = PrimaryIdentityStateMachine()
        val rescue = listOf(candidate(0, IdentityEvidenceTier.BODY_RESCUE, 0.30f))

        repeat(4) { frame -> machine.update(frame * 500L, rescue) }
        val verdict = machine.update(2_000L, rescue)

        assertEquals(PrimaryIdentityStates.NO_EVIDENCE, verdict.state)
        assertEquals("body_rescue", verdict.reason)
    }

    @Test
    fun `locked primary survives short face loss and unlocks after grace`() {
        val machine = PrimaryIdentityStateMachine()
        val strong = listOf(candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.8f))
        repeat(3) { frame -> machine.update(frame * 500L, strong) }
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, machine.currentState())

        val shortLoss = machine.update(1_500L, emptyList())
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, shortLoss.state)

        val longLoss = machine.update(2_700L, emptyList())
        assertEquals(PrimaryIdentityStates.NO_EVIDENCE, longLoss.state)
    }

    @Test
    fun `reset clears locked state`() {
        val machine = PrimaryIdentityStateMachine()
        val strong = listOf(candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.8f))
        repeat(3) { frame -> machine.update(frame * 500L, strong) }
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, machine.currentState())

        machine.reset()

        assertEquals(PrimaryIdentityStates.NO_EVIDENCE, machine.currentState())
        assertEquals(null, machine.lockedPrimaryIndex())
    }
}