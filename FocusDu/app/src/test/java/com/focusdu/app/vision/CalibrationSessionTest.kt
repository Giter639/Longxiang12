package com.focusdu.app.vision

import com.focusdu.app.core.FakeMonotonicClock
import com.focusdu.app.vision.identity.PrimaryIdentityCodec
import com.focusdu.app.vision.identity.PrimaryIdentityMath
import com.focusdu.app.vision.identity.PrimaryIdentityObservation
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.PoseVector3
import com.focusdu.app.vision.protocol.UpperBodyGeometry
import com.focusdu.app.vision.protocol.VisionObject
import com.focusdu.app.vision.protocol.VisionSample
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalibrationSessionTest {

    @Test
    fun frameThresholdAloneCannotCompleteWithoutIdentity() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())

        repeat(150) { index ->
            clock.advance(66)
            if (index % 8 == 0) {
                session.onVisionSample(sample(clock.nowMs()))
            }
            session.onFrame(frame(clock.nowMs()))
            session.tick(clock.nowMs())
        }

        assertEquals(CalibrationState.Saving, session.state.value)
        session.savePending("front", 1L, { error("unexpected write") }) { error("unexpected apply") }
        assertEquals(CalibrationIssue.MISSING_IDENTITY, (session.state.value as CalibrationState.Failed).reason)
    }

    private fun collectRound(session: CalibrationSession, clock: FakeMonotonicClock, observations: Int = 3) {
        session.start()
        repeat(150) { index ->
            clock.advance(40)
            val now = clock.nowMs()
            if (index % 40 == 10 && index / 40 < observations) {
                val observation = PrimaryIdentityObservation(
                    tsMs = now - 1, faceCenterX = 0.5f, faceCenterY = 0.4f, faceScale = 0.3f,
                    faceEmbedding = FloatArray(PrimaryIdentityMath.FACE_DIM).also { it[0] = 1f },
                    personCount = 1,
                )
                // 一次身份推理重复送达，下一张相机帧之前又被普通分析样本覆盖。
                repeat(3) { session.onVisionSample(sample(now - 1).copy(primaryIdentityObservation = observation)) }
            }
            session.onVisionSample(sample(now))
            session.onFrame(frame(now))
            session.tick()
        }
        assertEquals(CalibrationState.Saving, session.state.value)
    }

    @Test
    fun leavingDuringWriteDoesNotCancelSaveOrAllowEarlySuccess() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        val tip = com.focusdu.app.ui.common.CalibrationTip(clock)
        tip.onStarted(true)
        tip.dismiss()
        collectRound(session, clock)
        val writing = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var applied: PersonalBaseline? = null
        val job = launch {
            session.savePending("front", 42L, { baseline ->
                writing.complete(Unit)
                resume.await()
                val json = PrimaryIdentityCodec.encode(requireNotNull(baseline.primaryIdentity))
                baseline.copy(primaryIdentity = PrimaryIdentityCodec.decode(json))
            }) {
                assertEquals(CalibrationState.Saving, session.state.value)
                applied = it
            }
        }
        kotlinx.coroutines.withTimeout(3000) { writing.await() }
        session.cancel()
        session.start()
        assertEquals(CalibrationState.Saving, session.state.value)
        assertEquals(null, applied)
        resume.complete(Unit)
        job.join()
        val result = session.state.value as CalibrationState.Completed
        assertTrue(result.baseline === applied)
        assertEquals(150, result.baseline.sampleCount)
        assertTrue(result.activeValidMs >= 5000L)
        assertEquals(3, result.baseline.primaryIdentity?.sampleCount)
        tip.onStarted(true)
        assertEquals(5_000L, tip.remainingMs())
        session.invalidateCompleted()
        assertEquals(CalibrationState.Idle, session.state.value)
    }

    @Test
    fun retryDoesNotReusePreviousTemplateOrCountDuplicateObservations() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        var writes = 0
        var appliedAt = 0L
        suspend fun commit(at: Long) = session.savePending("front", at, { writes++; it }) { appliedAt = it.createdAtWall }
        collectRound(session, clock)
        commit(10L)
        commit(10L)
        collectRound(session, clock, observations = 2)
        commit(20L)
        assertEquals(CalibrationIssue.MISSING_IDENTITY, (session.state.value as CalibrationState.Failed).reason)
        assertEquals(1, writes)
        assertEquals(10L, appliedAt)
        collectRound(session, clock)
        commit(30L)
        assertEquals(2, writes)
        assertEquals(30L, appliedAt)
    }

    @Test
    fun storageErrorOrUnreadableTemplateKeepsWarningAndAllowsRetry() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        var warning = true
        repeat(2) { attempt ->
            collectRound(session, clock)
            session.savePending("front", 1L, {
                if (attempt == 0) throw java.io.IOException("write failed")
                it.copy(primaryIdentity = null)
            }) { warning = false }
            assertEquals(CalibrationIssue.SAVE_FAILED, (session.state.value as CalibrationState.Failed).reason)
            assertTrue(warning)
        }
        collectRound(session, clock)
        session.savePending("front", 2L, { it }) { warning = false }
        assertTrue(!warning)
        assertTrue(session.state.value is CalibrationState.Completed)
    }

    @Test
    fun invalidFaceScaleAndSamplesFromBeforeStartDoNotAdvanceProgress() {
        val clock = FakeMonotonicClock(1000L)
        val session = CalibrationSession(clock)
        session.start()
        session.onVisionSample(sample(999L))
        session.onFrame(frame(1000L))
        session.onVisionSample(sample(1010L).copy(faceScale = 0f))
        session.onFrame(frame(1020L))
        assertEquals(0, (session.state.value as CalibrationState.Running).frameCount)
        session.cancel()
        assertEquals(CalibrationState.Idle, session.state.value)
    }

    @Test
    fun occlusionPausesAndThenResumesWithoutResettingProgress() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(100)
        session.onVisionSample(sample(clock.nowMs()))
        repeat(20) {
            clock.advance(66)
            session.onFrame(frame(clock.nowMs()))
            session.tick(clock.nowMs())
        }
        val before = (session.state.value as CalibrationState.Running).frameCount

        clock.advance(100)
        session.onVisionSample(sample(clock.nowMs(), facePresent = false))
        repeat(8) {
            clock.advance(66)
            session.onFrame(frame(clock.nowMs()))
            session.tick(clock.nowMs())
        }
        val paused = session.state.value as CalibrationState.Running
        assertEquals(before, paused.frameCount)
        assertEquals(CalibrationIssue.OCCLUDED, paused.issue)

        clock.advance(100)
        session.onVisionSample(sample(clock.nowMs()))
        repeat(10) {
            clock.advance(66)
            session.onFrame(frame(clock.nowMs()))
            session.tick(clock.nowMs())
        }
        val resumed = session.state.value as CalibrationState.Running
        assertTrue(resumed.frameCount > before)
    }

    @Test
    fun lowConfidenceIsReportedAsAnIssue() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(100)
        session.onVisionSample(sample(clock.nowMs(), confidence = 0.2f))
        clock.advance(450)
        session.tick(clock.nowMs())

        val state = session.state.value as CalibrationState.Running
        assertEquals(CalibrationIssue.LOW_CONFIDENCE, state.issue)
    }

    @Test
    fun multiplePeoplePausesCalibrationUntilOnlyPrimaryRemains() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(100)
        val people = listOf(
            VisionObject("person", 0.9f, 0.1f, 0.1f, 0.4f, 0.9f, clock.nowMs()),
            VisionObject("person", 0.8f, 0.5f, 0.2f, 0.9f, 0.9f, clock.nowMs()),
        )
        session.onVisionSample(sample(clock.nowMs()).copy(objects = people))
        clock.advance(66)
        session.onFrame(frame(clock.nowMs()))
        clock.advance(450)
        session.tick(clock.nowMs())

        val paused = session.state.value as CalibrationState.Running
        assertEquals(CalibrationIssue.MULTIPLE_PEOPLE, paused.issue)
        assertEquals(0, paused.frameCount)
    }

    @Test
    fun cameraMovementIsReportedAndBlocksFrames() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(100)
        session.onVisionSample(sample(clock.nowMs()))
        clock.advance(66)
        session.onFrame(frame(clock.nowMs(), moving = true))
        clock.advance(450)
        session.tick(clock.nowMs())

        val state = session.state.value as CalibrationState.Running
        assertEquals(CalibrationIssue.CAMERA_MOVING, state.issue)
        assertEquals(0, state.frameCount)
    }

    @Test
    fun streamInterruptionIsReported() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(1_600)
        session.tick(clock.nowMs())

        val state = session.state.value as CalibrationState.Running
        assertEquals(CalibrationIssue.STREAM_INTERRUPTED, state.issue)
    }

    @Test
    fun startupGraceHidesMissingFirstSampleWithoutCountingActiveTime() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())
        clock.advance(1_400)
        session.tick(clock.nowMs())

        val warmingUp = session.state.value as CalibrationState.Running
        assertEquals(null, warmingUp.issue)
        assertEquals(0L, warmingUp.activeValidMs)

        clock.advance(200)
        session.tick(clock.nowMs())
        val interrupted = session.state.value as CalibrationState.Running
        assertEquals(CalibrationIssue.STREAM_INTERRUPTED, interrupted.issue)
        assertEquals(0L, interrupted.activeValidMs)
    }

    @Test
    fun delayedVisionProcessingUsesArrivalTimeForStreamHealth() {
        val clock = FakeMonotonicClock(1_000L)
        val session = CalibrationSession(clock)
        session.start()

        clock.advance(100)
        session.onFrame(frame(clock.nowMs()))
        session.onVisionSample(sample(clock.nowMs()))
        session.tick()

        // 模型处理造成 1.6s 采集到送达延迟；只要样本持续到达，就不应判成断流。
        clock.advance(1_700)
        session.onFrame(frame(clock.nowMs() - 1_600))
        session.onVisionSample(sample(clock.nowMs() - 1_600))
        session.tick()
        clock.advance(450)
        session.tick()
        clock.advance(450)
        session.tick()

        val state = session.state.value as CalibrationState.Running
        assertEquals(null, state.issue)
    }

    @Test
    fun insufficientFramesFailsAfterFifteenActiveSeconds() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())

        repeat(120) { index ->
            clock.advance(125)
            if (index % 4 == 0) {
                session.onVisionSample(sample(clock.nowMs()))
            }
            session.onFrame(frame(clock.nowMs()))
            session.tick(clock.nowMs())
        }

        val state = session.state.value as CalibrationState.Failed
        assertEquals(CalibrationIssue.INSUFFICIENT_FRAMES, state.reason)
    }

    @Test
    fun calibrationAtTwelvePointFiveFpsCompletesWithinFifteenSeconds() {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())

        repeat(150) {
            clock.advance(80)
            session.onVisionSample(sample(clock.nowMs()))
            session.onFrame(frame(clock.nowMs()))
            session.tick()
        }

        assertEquals(CalibrationState.Saving, session.state.value)
    }

    @Test
    fun insufficientUpperBodyFramesFailsCalibrationWithoutWriting() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        session.start(clock.nowMs())

        repeat(150) { index ->
            clock.advance(40)
            val now = clock.nowMs()
            if (index % 40 == 10) {
                val observation = PrimaryIdentityObservation(
                    tsMs = now - 1,
                    faceCenterX = 0.5f,
                    faceCenterY = 0.4f,
                    faceScale = 0.3f,
                    faceEmbedding = FloatArray(PrimaryIdentityMath.FACE_DIM).also { it[0] = 1f },
                    personCount = 1,
                )
                session.onVisionSample(sample(now - 1).copy(
                    upperBodyGeometry = null,
                    primaryIdentityObservation = observation,
                ))
            }
            session.onVisionSample(sample(now).copy(upperBodyGeometry = null))
            session.onFrame(frame(now))
            session.tick()
        }
        assertEquals(CalibrationState.Saving, session.state.value)

        var writes = 0
        session.savePending("front", 1L, { writes++; it }) {}

        assertEquals(
            CalibrationIssue.INSUFFICIENT_UPPER_BODY,
            (session.state.value as CalibrationState.Failed).reason,
        )
        assertEquals(0, writes)
    }

    @Test
    fun `X82 第二步把读写姿势合并进第一步的基线 身份模板不变`() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        assertFalse(session.startStudyPosture(clock.nowMs())) // 第一步没做完，第二步不可用

        collectRound(session, clock)
        session.savePending("front", 1L, { it }) {}
        val uprightState = session.state.value as CalibrationState.Completed
        assertEquals(CalibrationStage.UPRIGHT, uprightState.stage)
        val upright = uprightState.baseline
        assertEquals(null, upright.studyPosture)
        assertTrue(session.studyPostureAvailable())

        assertTrue(session.startStudyPosture(clock.nowMs()))
        repeat(150) {
            clock.advance(40)
            val now = clock.nowMs()
            session.onVisionSample(sample(now).copy(
                headPitchDeg = upright.pitchDeg + 39f, // 比坐正低 39°：真机实测写作业的幅度
                headYawDeg = upright.yawDeg - 2f,
                upperBodyForwardDeg = 18f,
                upperBodyForwardValid = true,
                upperBodyShoulderTiltDeg = -6f,
                upperBodyShoulderTiltValid = true,
            ))
            session.onFrame(frame(now))
            session.tick()
        }
        assertEquals(CalibrationState.Saving, session.state.value)

        var applied: PersonalBaseline? = null
        session.savePending("front", 2L, { it }) { applied = it }

        val done = session.state.value as CalibrationState.Completed
        assertEquals(CalibrationStage.STUDY_POSTURE, done.stage)
        val study = requireNotNull(done.baseline.studyPosture)
        assertEquals(upright.pitchDeg + 39f, study.pitchDeg)
        assertEquals(18f, study.forwardDeg)
        assertEquals(-6f, study.shoulderTiltDeg)
        assertEquals(150, study.sampleCount)
        assertEquals(upright.pitchDeg, done.baseline.pitchDeg) // 第一零点不变
        assertEquals(upright.primaryIdentity, done.baseline.primaryIdentity)
        assertTrue(applied === done.baseline)
        assertFalse(session.studyPostureAvailable())
    }

    @Test
    fun `X82 第二步姿势没有更低时提示重新摆姿势 第一步结果保留可重试`() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        collectRound(session, clock)
        session.savePending("front", 1L, { it }) {}
        assertTrue(session.startStudyPosture(clock.nowMs()))

        // 没有低头，和坐正时一样
        repeat(150) {
            clock.advance(40)
            val now = clock.nowMs()
            session.onVisionSample(sample(now))
            session.onFrame(frame(now))
            session.tick()
        }
        var writes = 1
        session.savePending("front", 2L, { writes++; it }) {}

        val failed = session.state.value as CalibrationState.Failed
        assertEquals(CalibrationIssue.STUDY_POSTURE_NOT_LOWER, failed.reason)
        assertEquals(CalibrationStage.STUDY_POSTURE, failed.stage)
        assertEquals(1, writes) // 没有覆盖第一步的基线
        assertTrue(session.studyPostureAvailable()) // 可以重新采集

        assertTrue(session.startStudyPosture(clock.nowMs()))
        val restarted = session.state.value as CalibrationState.Running
        assertEquals(CalibrationStage.STUDY_POSTURE, restarted.stage)
        assertEquals(0, restarted.frameCount) // 上一次第二步的帧不带入重试
    }

    @Test
    fun `X82 跳过第二步后第一步的基线保持可用 离开后第二步作废`() = runBlocking {
        val clock = FakeMonotonicClock()
        val session = CalibrationSession(clock)
        collectRound(session, clock)
        session.savePending("front", 1L, { it }) {}

        val completed = session.state.value as CalibrationState.Completed
        assertEquals(null, completed.baseline.studyPosture)
        assertTrue(session.studyPostureAvailable())

        session.invalidateCompleted() // 页面直接「下一步」离开后再回来：从头校准
        assertEquals(CalibrationState.Idle, session.state.value)
        assertFalse(session.startStudyPosture(clock.nowMs()))
    }

    private fun frame(now: Long, moving: Boolean = false) = CameraFrame(
        tsMs = now,
        seq = now,
        width = 640,
        height = 480,
        rotationDegrees = 0,
        isFrontFacing = true,
        isDeviceMoving = moving,
        nv21 = byteArrayOf(),
    )

    private fun sample(
        now: Long,
        facePresent: Boolean = true,
        confidence: Float = 0.9f,
    ) = VisionSample(
        tsMs = now,
        seq = now,
        facePresent = facePresent,
        conf = confidence,
        faceScale = 0.3f,
        headPitchDeg = 8f,
        headYawDeg = 3f,
        headForwardDeg = 4f,
        shoulderTiltDeg = 2f,
        eyeOpenRatio = 0.9f,
        blinkRatePerMin = 16f,
        mouthOpenRatio = 0.05f,
        lumFace = 128f,
        lumDesktop = 96f,
        lumBackground = 110f,
        overexposureRatio = 0.02f,
        leftRightDelta = 12f,
        lightClass = "normal",
        atDesk = true,
        offScreenRatio = 0.05f,
        headStability = 0.93f,
        distanceBand = "normal",
        upperBodyGeometry = UpperBodyGeometry(
            earShoulder = PoseVector3(0f, -0.4f, 0f),
            shoulderAxis = PoseVector3(0.4f, 0f, 0f),
            shoulderWidthMeters = 0.4f,
        ),
        postureEvent = "none",
        drowsiness = "none",
        state = FusionState.NORMAL,
    )
}
