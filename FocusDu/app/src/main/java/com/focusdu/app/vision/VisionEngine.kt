package com.focusdu.app.vision

import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.vision.identity.PrimaryIdentityProfile
import com.focusdu.app.vision.protocol.FusionState
import com.focusdu.app.vision.protocol.HybridRawFeatures
import com.focusdu.app.vision.protocol.TrainingRawFeatures
import com.focusdu.app.vision.protocol.VisionSample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 视觉引擎抽象（X00 接口协议）。
 * R4 实现真引擎（建议类名 MediaPipeVisionEngine），完成后到 AppContainer 替换绑定即可，
 * 客户端其余代码一行不用动 —— 这就是「D3 晚出算法首版，客户端不空转」的落点。
 */
interface VisionEngine {
    /** 每秒 2~8 个样本（与取流帧率匹配）；实现方负责流的异常重启 */
    fun samples(): Flow<VisionSample>
    fun stop()

    /**
     * 注入个人基线（T1-04）：P03 校准完成、P04 写入或 App 重启恢复后由上层调用，null 表示无基线。
     * 不依赖基线的实现（如 Mock）保持默认空实现。
     */
    fun setBaseline(baseline: PersonalBaseline?) {}

    /** X63：校准/训练场景采集期间输出主用户特征观察，不启用过滤。 */
    fun setIdentityEnrollmentEnabled(enabled: Boolean) {}

    /** X63：训练场景完成后注入临时主用户模板；null 清除并恢复个人基线模板。 */
    fun setTemporaryPrimaryIdentity(profile: PrimaryIdentityProfile?) {}

    /** X68：新专注会话开始时丢弃会话内上半身模板自适应结果。 */
    fun resetSessionIdentityAdaptation() {}

    /** X71：校准期间临时指定机位方向；null 表示使用当前基线保存的机位模式。 */
    fun setCameraPlacementOverride(placement: CameraPlacement?) {}

    /**
     * P03 校准专用模式：降低目标检测频率，并跳过眨眼、困倦、注意力、离屏、融合等
     * 非校准计算；只在采集校准所需的人脸、姿态、身份和多人保护结果时开启。
     */
    fun setCalibrationModeEnabled(enabled: Boolean) {}
}

/**
 * 骨架期开发与演示引擎：按脚本循环输出六态，让 P07 实时小窗、提醒引擎、
 * 报告全链路在无相机、无算法的情况下就能跑通（R1 骨架验收靠它）。
 * 脚本一个周期 70 秒：正常8 → 偏近10 → 正常4 → 低头14 → 正常4 →
 * 困倦10 → 正常4 → 离屏6 → 正常4 → 离开6。
 * （低头/困倦/离屏段的持续时长均超过提醒引擎 persist 阈值，能稳定触发演示提醒）
 */
class MockVisionEngine(
    private val clock: MonotonicClock,
    private val scope: CoroutineScope,
) : VisionEngine {

    private val flow = MutableSharedFlow<VisionSample>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private var job: Job? = null

    override fun samples(): Flow<VisionSample> {
        ensureStarted()
        return flow
    }

    private fun ensureStarted() {
        if (job?.isActive == true) return
        job = scope.launch {
            var seq = 0L
            while (isActive) {
                flow.emit(mockSample(scriptState(seq), seq))
                seq++
                delay(500)
            }
        }
    }

    override fun stop() {
        job?.cancel()
    }

    private fun scriptState(seq: Long): FusionState {
        val t = (seq / 2L) % 78L   // 每 500ms 一帧 → 秒序号，78 秒一个周期
        return when {
            t in 0L..7L -> FusionState.NORMAL
            t in 8L..17L -> FusionState.NEAR
            t in 18L..21L -> FusionState.NORMAL
            t in 22L..26L -> FusionState.HEAD_DOWN
            t in 27L..31L -> FusionState.LEANING_FORWARD
            t in 32L..35L -> FusionState.SHOULDER_TILT
            t in 36L..39L -> FusionState.NORMAL
            t in 40L..49L -> FusionState.DROWSY
            t in 50L..53L -> FusionState.NORMAL
            t in 54L..59L -> FusionState.DISTRACTED_LEFT
            t in 60L..63L -> FusionState.NORMAL
            t in 64L..69L -> FusionState.LOOKING_AT_DEVICE
            t in 70L..73L -> FusionState.NORMAL
            else -> FusionState.AWAY
        }
    }

    private fun mockSample(state: FusionState, seq: Long): VisionSample {
        val jitter = ((seq % 7) - 3) * 0.01f
        val risky = state != FusionState.NORMAL && state != FusionState.AWAY
        return VisionSample(
            tsMs = clock.nowMs(),
            seq = seq,
            facePresent = state != FusionState.AWAY,
            conf = 0.94f + jitter,
            faceScale = if (state == FusionState.NEAR) 0.42f else 0.30f,
            headPitchDeg = when (state) {
                FusionState.HEAD_DOWN -> 28f
                FusionState.LOOKING_AT_DEVICE -> 6f
                else -> 8f
            },
            headYawDeg = when (state) {
                FusionState.DISTRACTED_LEFT -> -30f
                FusionState.DISTRACTED_RIGHT -> 30f
                FusionState.LOOKING_AT_DEVICE -> 3f
                else -> 3f + jitter * 10
            },
            relativeHeadPitchDeg = when (state) {
                FusionState.HEAD_DOWN -> 20f
                FusionState.LOOKING_AT_DEVICE -> -2f
                else -> 0f
            },
            relativeHeadYawDeg = when (state) {
                FusionState.DISTRACTED_LEFT -> -30f
                FusionState.DISTRACTED_RIGHT -> 30f
                FusionState.LOOKING_AT_DEVICE -> -27f
                else -> jitter * 10
            },
            baselineHeadPitchDeg = 8f,
            baselineHeadYawDeg = 30f,
            baselineCalibrated = true,
            headForwardDeg = if (state == FusionState.LEANING_FORWARD) 18f else 4f,
            shoulderTiltDeg = if (state == FusionState.SHOULDER_TILT) 10f else 2f,
            eyeOpenRatio = if (state == FusionState.DROWSY) 0.25f else 0.9f,
            blinkRatePerMin = if (state == FusionState.DROWSY) 8f else 16f,
            mouthOpenRatio = 0.05f,
            lumFace = 128f,
            lumDesktop = 96f,
            lumBackground = 110f,
            overexposureRatio = 0.02f,
            leftRightDelta = 12f,
            lightClass = "normal",
            atDesk = state != FusionState.AWAY,
            offScreenRatio = if (
                state == FusionState.DISTRACTED_LEFT || state == FusionState.DISTRACTED_RIGHT
            ) 0.8f else 0.05f,
            headStability = 0.93f,
            distanceBand = when {
                state == FusionState.NEAR -> "veryNear"
                risky -> "near"
                else -> "normal"
            },
            postureEvent = when (state) {
                FusionState.HEAD_DOWN -> "headDown"
                FusionState.LEANING_FORWARD -> "leaningForward"
                FusionState.SHOULDER_TILT -> "shoulderTilt"
                else -> "none"
            },
            postureEvents = when (state) {
                FusionState.HEAD_DOWN -> listOf("headDown")
                FusionState.LEANING_FORWARD -> listOf("leaningForward")
                FusionState.SHOULDER_TILT -> listOf("shoulderTilt")
                else -> emptyList()
            },
            upperBodyForwardDeg = if (state == FusionState.LEANING_FORWARD) 18f else 0f,
            upperBodySideDeg = 0f,
            upperBodyVectorAngleDeg = if (state == FusionState.LEANING_FORWARD) 18f else 0f,
            upperBodyShoulderTiltDeg = if (state == FusionState.SHOULDER_TILT) 10f else 0f,
            upperBodyForwardValid = state == FusionState.LEANING_FORWARD,
            upperBodyShoulderTiltValid = state == FusionState.SHOULDER_TILT,
            drowsiness = when (state) {
                FusionState.DROWSY -> "moderate"
                else -> "none"
            },
            state = state,
            attentionState = when (state) {
                FusionState.NORMAL -> "normal"
                FusionState.LOOKING_AT_DEVICE -> "looking_at_device"
                FusionState.DISTRACTED_LEFT -> "distracted_left"
                FusionState.DISTRACTED_RIGHT -> "distracted_right"
                else -> "unknown"
            },
            poseBackend = "mock",
            poseQuality = "invalid",
            hybridFeatures = HybridRawFeatures(
                relativePitchDeg = when (state) {
                    FusionState.HEAD_DOWN -> 20f
                    FusionState.LOOKING_AT_DEVICE -> -2f
                    else -> 0f
                },
                relativeYawDeg = when (state) {
                    FusionState.DISTRACTED_LEFT -> -30f
                    FusionState.DISTRACTED_RIGHT -> 30f
                    FusionState.LOOKING_AT_DEVICE -> -27f
                    else -> jitter * 10
                },
                scaleRatio = if (state == FusionState.NEAR) 1.4f else 1f,
                faceCenterX = if (state == FusionState.AWAY) 0f else 0.5f,
                faceCenterY = if (state == FusionState.AWAY) 0f else 0.45f,
                eyeOpenRatio = if (state == FusionState.DROWSY) 0.25f else 0.9f,
                mouthOpenRatio = 0.05f,
                smileRatio = 0.1f,
                earX = 0f,
                earY = 0f,
                earZ = 0f,
                shoulderX = 0f,
                shoulderY = 0f,
                shoulderZ = 0f,
                shoulderAxisX = 0f,
                shoulderAxisY = 0f,
                shoulderAxisZ = 0f,
                lumFace = if (state == FusionState.AWAY) 0f else 128f,
                lumFrame = 110f,
            ),
            trainingFeatures = TrainingRawFeatures(
                rawPitchDeg = when (state) {
                    FusionState.HEAD_DOWN -> 28f
                    FusionState.LOOKING_AT_DEVICE -> 6f
                    else -> 8f
                },
                rawYawDeg = when (state) {
                    FusionState.DISTRACTED_LEFT -> -30f
                    FusionState.DISTRACTED_RIGHT -> 30f
                    FusionState.LOOKING_AT_DEVICE -> 3f
                    else -> 3f + jitter * 10
                },
                faceScale = if (state == FusionState.NEAR) 0.42f else 0.30f,
                faceCenterX = if (state == FusionState.AWAY) 0f else 0.5f,
                faceCenterY = if (state == FusionState.AWAY) 0f else 0.45f,
                eyeOpenRatio = if (state == FusionState.DROWSY) 0.25f else 0.9f,
                mouthOpenRatio = 0.05f,
                smileRatio = 0.1f,
                earX = 0f,
                earY = 0f,
                earZ = 0f,
                shoulderX = 0f,
                shoulderY = 0f,
                shoulderZ = 0f,
                shoulderAxisX = 0f,
                shoulderAxisY = 0f,
                shoulderAxisZ = 0f,
                lumFace = if (state == FusionState.AWAY) 0f else 128f,
                lumFrame = 110f,
            ),
        )
    }
}
