package com.focusdu.app.vision.identity

import org.junit.Assert.assertEquals
import org.junit.Test

class PrimaryIdentityStateMachineTest {

    private fun candidate(
        index: Int,
        tier: IdentityEvidenceTier,
        similarity: Float?,
        centerX: Float? = null,
        centerY: Float? = null,
    ) = PrimaryIdentityStateMachine.Candidate(
        index = index,
        tier = tier,
        faceSimilarity = similarity,
        anchorOk = true,
        centerX = centerX,
        centerY = centerY,
    )

    private fun lockPrimary(
        machine: PrimaryIdentityStateMachine,
        index: Int = 0,
        similarity: Float = 0.8f,
        centerX: Float = 0.5f,
        centerY: Float = 0.4f,
    ) {
        repeat(3) { frame ->
            machine.update(
                frame * 500L,
                listOf(candidate(index, IdentityEvidenceTier.FACE_MATCH, similarity, centerX, centerY)),
            )
        }
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, machine.currentState())
    }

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

    @Test
    fun `frame local index swap keeps the same primary locked`() {
        val machine = PrimaryIdentityStateMachine()
        lockPrimary(machine, index = 0, centerX = 0.5f, centerY = 0.4f)

        // 两人靠近时 FaceLandmarker 每帧返回顺序可能交换：主用户从 index 0 变到 index 1。
        val swapped = machine.update(
            2_000L,
            listOf(
                candidate(0, IdentityEvidenceTier.BACKGROUND, 0.10f, 0.52f, 0.4f),
                candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.78f, 0.50f, 0.40f),
            ),
        )

        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, swapped.state)
        assertEquals(1, swapped.primaryIndex)
    }

    @Test
    fun `locked primary ignores a far stronger face until hold expires`() {
        val machine = PrimaryIdentityStateMachine()
        lockPrimary(machine, index = 0, centerX = 0.45f, centerY = 0.40f)

        val farStranger = machine.update(
            2_000L,
            listOf(
                candidate(0, IdentityEvidenceTier.FACE_MATCH, 0.45f, 0.45f, 0.40f),
                candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.90f, 0.90f, 0.40f),
            ),
        )
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, farStranger.state)
        assertEquals(0, farStranger.primaryIndex)

        val afterHold = machine.update(
            3_300L,
            listOf(candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.90f, 0.90f, 0.4f)),
        )
        assertEquals(PrimaryIdentityStates.PENDING, afterHold.state)
        machine.update(
            3_800L,
            listOf(candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.90f, 0.90f, 0.4f)),
        )
        val relocked = machine.update(
            4_300L,
            listOf(candidate(1, IdentityEvidenceTier.FACE_MATCH, 0.90f, 0.90f, 0.4f)),
        )
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, relocked.state)
        assertEquals(1, relocked.primaryIndex)
    }

    @Test
    fun `background similarity between enter and exit thresholds never locks`() {
        val machine = PrimaryIdentityStateMachine()
        val background = listOf(candidate(0, IdentityEvidenceTier.NONE, 0.45f, 0.5f, 0.4f))
        repeat(5) { frame ->
            val verdict = machine.update(frame * 500L, background)
            assertEquals(PrimaryIdentityStates.NO_EVIDENCE, verdict.state)
            assertEquals(null, verdict.primaryIndex)
        }
    }

    @Test
    fun `body rescue keeps lock through a short face loss`() {
        val machine = PrimaryIdentityStateMachine()
        lockPrimary(machine, index = 0, centerX = 0.5f, centerY = 0.4f)

        val rescue = machine.update(
            2_000L,
            listOf(candidate(0, IdentityEvidenceTier.BODY_RESCUE, null, 0.5f, 0.6f)),
        )
        assertEquals(PrimaryIdentityStates.PRIMARY_LOCKED, rescue.state)
        assertEquals("body_rescue", rescue.reason)

        val expired = machine.update(3_300L, emptyList())
        assertEquals(PrimaryIdentityStates.NO_EVIDENCE, expired.state)
    }

    @Test
    fun `index permutation over 1000 frames never flips the locked primary`() {
        val machine = PrimaryIdentityStateMachine()
        lockPrimary(machine, index = 0, centerX = 0.50f, centerY = 0.40f)
        var wrongFrames = 0

        repeat(1_000) { frame ->
            val primaryIndex = frame % 2
            val otherIndex = 1 - primaryIndex
            val verdict = machine.update(
                2_000L + frame * 100L,
                listOf(
                    candidate(
                        primaryIndex,
                        IdentityEvidenceTier.FACE_MATCH,
                        0.78f + (frame % 5) * 0.01f,
                        0.50f + (frame % 3) * 0.01f,
                        0.40f,
                    ),
                    candidate(otherIndex, IdentityEvidenceTier.NONE, 0.45f, 0.53f, 0.40f),
                ),
            )
            if (verdict.state != PrimaryIdentityStates.PRIMARY_LOCKED ||
                verdict.primaryIndex != primaryIndex
            ) {
                wrongFrames++
            }
        }

        assertEquals(0, wrongFrames)
    }

    @Test
    fun `reported close and front-back scenarios always lock the calibrated primary`() {        data class Scenario(
            val name: String,
            val primaryIndex: Int,
            val primarySimilarity: Float,
            val primaryX: Float,
            val otherIndex: Int,
            val otherSimilarity: Float,
            val otherTier: IdentityEvidenceTier,
            val otherX: Float,
        )

        val scenarios = listOf(
            // 1. 主用户和室友站得近：室友 0.45 落在旧的 0.36 退出阈值内，但应按陌生人处理。
            Scenario("close", 0, 0.80f, 0.50f, 1, 0.45f, IdentityEvidenceTier.NONE, 0.54f),
            // 2. 主用户在室友后面、室友靠镜头更近：室友不能被低阈值抬成主用户。
            Scenario("primary_behind", 1, 0.74f, 0.51f, 0, 0.47f, IdentityEvidenceTier.NONE, 0.50f),
            // 3. 室友站在主用户后面且离得远：小脸相似度低，主用户应正常锁定。
            Scenario("other_far_behind", 0, 0.76f, 0.50f, 1, 0.15f, IdentityEvidenceTier.BACKGROUND, 0.88f),
        )

        for (scenario in scenarios) {
            val machine = PrimaryIdentityStateMachine()
            var verdict = machine.update(
                0L,
                listOf(
                    candidate(
                        scenario.otherIndex,
                        scenario.otherTier,
                        scenario.otherSimilarity,
                        scenario.otherX,
                        0.40f,
                    ),
                    candidate(
                        scenario.primaryIndex,
                        IdentityEvidenceTier.FACE_MATCH,
                        scenario.primarySimilarity,
                        scenario.primaryX,
                        0.40f,
                    ),
                ),
            )
            repeat(2) { frame ->
                verdict = machine.update(
                    (frame + 1) * 500L,
                    listOf(
                        candidate(
                            scenario.primaryIndex,
                            IdentityEvidenceTier.FACE_MATCH,
                            scenario.primarySimilarity,
                            scenario.primaryX,
                            0.40f,
                        ),
                        candidate(
                            scenario.otherIndex,
                            scenario.otherTier,
                            scenario.otherSimilarity,
                            scenario.otherX,
                            0.40f,
                        ),
                    ),
                )
            }
            assertEquals(scenario.name, PrimaryIdentityStates.PRIMARY_LOCKED, verdict.state)
            assertEquals(scenario.name, scenario.primaryIndex, verdict.primaryIndex)
        }
    }
}