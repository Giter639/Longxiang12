package com.focusdu.app.vision

import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.vision.algo.BaselineCalculator
import com.focusdu.app.vision.algo.CalibrationFrameFeatures
import com.focusdu.app.vision.identity.PrimaryIdentityAccumulator
import com.focusdu.app.vision.protocol.VisionSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.min

enum class CalibrationIssue {
    OCCLUDED,
    MULTIPLE_PEOPLE,
    LOW_CONFIDENCE,
    CAMERA_MOVING,
    STREAM_INTERRUPTED,
    INSUFFICIENT_FRAMES,
    INSUFFICIENT_UPPER_BODY,
    MISSING_IDENTITY,
    SAVE_FAILED,
    CAMERA_UNAVAILABLE,
}

sealed interface CalibrationState {
    data object Idle : CalibrationState

    data class Running(
        val frameCount: Int,
        val requiredFrames: Int,
        val activeValidMs: Long,
        val requiredMs: Long,
        val progress: Float,
        val issue: CalibrationIssue?,
    ) : CalibrationState

    data object Saving : CalibrationState

    data class Completed(
        val frameCount: Int,
        val activeValidMs: Long,
        val baseline: PersonalBaseline,
    ) : CalibrationState

    data class Failed(
        val reason: CalibrationIssue,
        val frameCount: Int,
    ) : CalibrationState
}

/**
 * T1-02/T1-03 的纯逻辑状态机。
 *
 * 质量判定只消费 R3 能确定的输入：
 * - 人脸是否出现、R4 给出的置信度；
 * - R3 根据设备传感器判断的相机移动；
 * - 相机帧或算法样本是否断流。
 *
 * 异常期间不累计有效帧和有效时长；异常恢复后从原进度继续，不要求重新校准。
 */
class CalibrationSession(
    private val clock: MonotonicClock,
    private val config: Config = Config(),
) {
    data class Config(
        val requiredFrames: Int = BaselineCalculator.MIN_VALID_FRAMES,
        val requiredActiveMs: Long = 5_000,
        val maxActiveMs: Long = 15_000, // X79：12.5fps 设备采满 150 帧约需 12 秒
        val startupGraceMs: Long = 1_500,
        val frameTimeoutMs: Long = 1_000,
        val sampleTimeoutMs: Long = 1_500,
        val issueConfirmMs: Long = 400,
    )

    private val _state = MutableStateFlow<CalibrationState>(CalibrationState.Idle)
    val state: StateFlow<CalibrationState> = _state.asStateFlow()

    private var running = false
    private val frames = mutableListOf<CalibrationFrameFeatures>()
    private val validFrames get() = frames.size
    private var identity = PrimaryIdentityAccumulator()
    private var lastIdentityAtMs = Long.MIN_VALUE
    private var startedAtMs = 0L
    private var activeValidMs = 0L
    private var lastTickMs = 0L
    private var lastFrameReceivedAtMs = MISSING_RECEIVED_AT_MS
    private var lastVisionSampleCapturedAtMs = Long.MIN_VALUE
    private var lastVisionSampleReceivedAtMs = MISSING_RECEIVED_AT_MS
    private var latestSample: VisionSample? = null
    private var candidateIssue: CalibrationIssue? = null
    private var candidateSinceMs = 0L
    private var visibleIssue: CalibrationIssue? = null

    fun start(nowMs: Long = clock.nowMs()) {
        if (_state.value is CalibrationState.Saving) return
        running = true
        startedAtMs = nowMs
        latestFrameMoving = false
        frames.clear()
        identity = PrimaryIdentityAccumulator()
        lastIdentityAtMs = Long.MIN_VALUE
        activeValidMs = 0L
        lastTickMs = nowMs
        lastFrameReceivedAtMs = MISSING_RECEIVED_AT_MS
        lastVisionSampleCapturedAtMs = Long.MIN_VALUE
        lastVisionSampleReceivedAtMs = MISSING_RECEIVED_AT_MS
        latestSample = null
        candidateIssue = CalibrationIssue.STREAM_INTERRUPTED
        candidateSinceMs = nowMs
        visibleIssue = null
        publish(nowMs)
    }

    fun onFrame(frame: CameraFrame) {
        if (!running || frame.tsMs < startedAtMs) return
        val nowMs = clock.nowMs()
        lastFrameReceivedAtMs = nowMs
        val issue = currentRawIssue(nowMs, frame.isDeviceMoving)
        updateIssue(issue, nowMs)
        if (issue == null) {
            latestSample?.toCalibrationFeatures()?.let { frames.add(it) }
        }
        publish(nowMs)
    }

    fun onVisionSample(sample: VisionSample) {
        if (!running || sample.tsMs < startedAtMs || sample.tsMs < lastVisionSampleCapturedAtMs) return
        val nowMs = clock.nowMs()
        latestSample = sample
        lastVisionSampleCapturedAtMs = sample.tsMs
        lastVisionSampleReceivedAtMs = nowMs
        val issue = currentRawIssue(nowMs, latestFrameMoving)
        updateIssue(issue, nowMs)
        // 身份推理是低频的，等下一张相机帧再读可能已被普通分析样本覆盖。
        val observation = sample.primaryIdentityObservation
        if (issue == null && observation != null && observation.tsMs in startedAtMs..sample.tsMs &&
            observation.tsMs > lastIdentityAtMs
        ) {
            identity.add(observation)
            lastIdentityAtMs = observation.tsMs
        }
        publish(nowMs)
    }

    /** ViewModel 每 250ms 调用一次，用于识别断流并在异常暂停时停止累计时长。 */
    fun tick(nowMs: Long = clock.nowMs()) {
        if (!running) return
        val delta = (nowMs - lastTickMs).coerceIn(0L, MAX_TICK_STEP_MS)
        lastTickMs = nowMs
        val issue = currentRawIssue(nowMs, latestFrameMoving)
        updateIssue(issue, nowMs)
        if (issue == null) {
            activeValidMs += delta
        }
        publish(nowMs)
    }

    fun fail(reason: CalibrationIssue) {
        if (!running) return
        running = false
        _state.value = CalibrationState.Failed(reason, validFrames)
    }

    /** 仅由应用级单个串行收集器调用。保存和应用都完成后才允许进入 P04。 */
    internal suspend fun savePending(
        cameraPlacementTag: String,
        createdAtWall: Long,
        save: suspend (PersonalBaseline) -> PersonalBaseline,
        applySaved: (PersonalBaseline) -> Unit,
    ) {
        if (_state.value !is CalibrationState.Saving) return
        fun reject(issue: CalibrationIssue) {
            _state.value = CalibrationState.Failed(issue, validFrames)
        }
        try {
            if (validFrames < BaselineCalculator.MIN_VALID_FRAMES) return reject(CalibrationIssue.INSUFFICIENT_FRAMES)
            val profile = identity.buildProfile()?.takeIf { p -> p.faceEmbedding.any { it != 0f } }
                ?: return reject(CalibrationIssue.MISSING_IDENTITY)
            val baseline = BaselineCalculator.compute(frames, cameraPlacementTag, createdAtWall, profile)
                ?: return reject(CalibrationIssue.INSUFFICIENT_FRAMES)
            if (baseline.upperBodyLean == null) {
                return reject(CalibrationIssue.INSUFFICIENT_UPPER_BODY)
            }
            val saved = save(baseline)
            checkNotNull(saved.primaryIdentity)
            applySaved(saved)
            _state.value = CalibrationState.Completed(validFrames, activeValidMs, saved)
        } catch (cancelled: CancellationException) {
            _state.value = CalibrationState.Idle
            throw cancelled
        } catch (_: Exception) {
            reject(CalibrationIssue.SAVE_FAILED)
        }
    }

    fun invalidateCompleted() {
        if (_state.value is CalibrationState.Completed) _state.value = CalibrationState.Idle
    }

    /** 离开 P03 时取消进行中的校准；已经完成的结果保留给 P04 使用。 */
    fun cancel() {
        if (_state.value is CalibrationState.Running) {
            running = false
            _state.value = CalibrationState.Idle
        }
    }

    private var latestFrameMoving = false

    private fun currentRawIssue(nowMs: Long, cameraMoving: Boolean): CalibrationIssue? {
        latestFrameMoving = cameraMoving
        val sample = latestSample ?: return CalibrationIssue.STREAM_INTERRUPTED
        return when {
            (sample.primaryIdentityObservation?.personCount ?: 0) > 1 ||
                sample.objects.count { it.label.equals("person", ignoreCase = true) } > 1 ->
                CalibrationIssue.MULTIPLE_PEOPLE
            !sample.facePresent -> CalibrationIssue.OCCLUDED
            !sample.conf.isFinite() || sample.conf < BaselineCalculator.MIN_VALID_CONF ||
                !sample.faceScale.isFinite() || sample.faceScale <= 0f -> CalibrationIssue.LOW_CONFIDENCE
            cameraMoving -> CalibrationIssue.CAMERA_MOVING
            lastFrameReceivedAtMs == MISSING_RECEIVED_AT_MS ||
                lastVisionSampleReceivedAtMs == MISSING_RECEIVED_AT_MS ||
                nowMs - lastFrameReceivedAtMs > config.frameTimeoutMs ||
                nowMs - lastVisionSampleReceivedAtMs > config.sampleTimeoutMs ->
                CalibrationIssue.STREAM_INTERRUPTED
            else -> null
        }
    }

    private fun updateIssue(issue: CalibrationIssue?, nowMs: Long) {
        if (issue != candidateIssue) {
            candidateIssue = issue
            candidateSinceMs = nowMs
        }
        val startupGraceActive = nowMs - startedAtMs < config.startupGraceMs &&
            lastVisionSampleReceivedAtMs == MISSING_RECEIVED_AT_MS
        val visibleCandidate = if (
            startupGraceActive && issue == CalibrationIssue.STREAM_INTERRUPTED
        ) {
            null
        } else {
            issue
        }
        visibleIssue = when {
            visibleCandidate == null -> null
            visibleCandidate != visibleIssue -> {
                if (nowMs - candidateSinceMs >= config.issueConfirmMs) visibleCandidate else visibleIssue
            }
            else -> visibleCandidate
        }
    }

    private fun publish(@Suppress("UNUSED_PARAMETER") nowMs: Long) {
        if (!running) return
        when {
            validFrames >= config.requiredFrames &&
                activeValidMs >= config.requiredActiveMs -> {
                running = false
                _state.value = CalibrationState.Saving
            }
            activeValidMs >= config.maxActiveMs &&
                validFrames < config.requiredFrames -> {
                running = false
                _state.value = CalibrationState.Failed(
                    CalibrationIssue.INSUFFICIENT_FRAMES,
                    validFrames,
                )
            }
            else -> {
                val progress = min(
                    1f,
                    min(
                        validFrames.toFloat() / config.requiredFrames,
                        activeValidMs.toFloat() / config.requiredActiveMs,
                    ),
                )
                _state.value = CalibrationState.Running(
                    frameCount = validFrames,
                    requiredFrames = config.requiredFrames,
                    activeValidMs = activeValidMs,
                    requiredMs = config.requiredActiveMs,
                    progress = progress,
                    issue = visibleIssue,
                )
            }
        }
    }

    private companion object {
        const val MAX_TICK_STEP_MS = 500L
        const val MISSING_RECEIVED_AT_MS = Long.MIN_VALUE
    }
}
