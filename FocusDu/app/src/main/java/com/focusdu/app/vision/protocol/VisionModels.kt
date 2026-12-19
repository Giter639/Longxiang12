package com.focusdu.app.vision.protocol

import com.focusdu.app.vision.StudyPosture
import com.focusdu.app.vision.identity.IdentityFilterTelemetry
import com.focusdu.app.vision.identity.PrimaryIdentityObservation

/**
 * R4 融合状态输出。客户端 UI、提醒和报告只消费这里的统一状态，
 * 阈值与滞回在算法端，客户端（X18）只做防抖显示与断流兜底。
 */
enum class FusionState(val label: String) {
    NORMAL("正常"),
    NEAR("偏近"),
    HEAD_DOWN("低头"),
    LEANING_FORWARD("身体前倾"),
    SHOULDER_TILT("肩线倾斜"),
    LOOKING_AT_DEVICE("看本机"),
    DISTRACTED_LEFT("向左走神"),
    DISTRACTED_RIGHT("向右走神"),
    DROWSY("困倦"),
    AWAY("离开"),
    UNKNOWN("未知"),
    PASTING("趴着"),
}

enum class UnknownReason {
    NO_BASELINE,
    STALE_CALIBRATION,
    FACE_OCCLUDED,
    PERSON_CHECKING,
    UNDEFINED_STATE,
    SIGNAL_TOO_WEAK,
    CAMERA_UNAVAILABLE,
    STREAM_INTERRUPTED,
}

/** X78：桌面半身姿态判定实际依赖的 Pose 上半身关键点。 */
enum class PoseKeyPoint(val index: Int) {
    NOSE(0),
    LEFT_EYE(2),
    RIGHT_EYE(5),
    LEFT_EAR(7),
    RIGHT_EAR(8),
    LEFT_SHOULDER(11),
    RIGHT_SHOULDER(12),
}

data class PoseKeyPointState(
    val keyPoint: PoseKeyPoint,
    val confidence: Float,
    val available: Boolean,
)

/** X78/X80：Pose 诊断状态，仅用于调试小窗和 P03 提示，不参与状态判定。 */
enum class PoseDiagnosticStatus {
    NO_RESULT,
    PERSON_DETECTED,
    HOLDING_LAST,
    NO_PERSON,
    SCENE_NO_PERSON,
}

data class PoseDiagnostics(
    val status: PoseDiagnosticStatus = PoseDiagnosticStatus.NO_RESULT,
    val keyPoints: List<PoseKeyPointState> = emptyList(),
) {
    val personDetected: Boolean
        get() = status == PoseDiagnosticStatus.PERSON_DETECTED ||
            status == PoseDiagnosticStatus.HOLDING_LAST

    val missingPoints: List<PoseKeyPointState>
        get() = keyPoints.filter { !it.available }
}

/**
 * 接口协议 v0（docs/接口协议v0.md）的内存对象。
 * R4 的真引擎（MediaPipe 等）负责产出它；JSON 形态仅用于落盘对齐与复赛文档，进程内传对象即可。
 * 字段含义与单位见协议文档，改动协议由 R4 定稿（R1 已于 2026-11-22 豁免双签，走正常 PR）。
 */
data class VisionSample(
    val tsMs: Long,               // 单调时钟毫秒
    val seq: Long,                // 递增帧号
    // 人脸
    val facePresent: Boolean,
    val conf: Float,              // 检测置信度 0~1，<0.5 的样本客户端视为无效
    val faceScale: Float,         // 脸部尺度（与个人基线比较得距离档位）
    val headPitchDeg: Float,      // 相机坐标系原始俯仰：正=低头
    val headYawDeg: Float,        // 相机坐标系原始偏航
    val relativeHeadPitchDeg: Float = headPitchDeg, // 相对个人校准零点
    val relativeHeadYawDeg: Float = headYawDeg,     // 相对个人校准零点
    val baselineHeadPitchDeg: Float? = null,
    val baselineHeadYawDeg: Float? = null,
    val baselineCalibrated: Boolean = false,
    val headForwardDeg: Float,    // 前倾（侧视模式才有意义）
    val shoulderTiltDeg: Float,   // 肩线倾角
    // 眼部
    val eyeOpenRatio: Float,      // 0=闭眼 1=睁眼
    val blinkRatePerMin: Float,
    val mouthOpenRatio: Float,
    // 光照
    val lumFace: Float,
    val lumDesktop: Float,
    val lumBackground: Float,
    val overexposureRatio: Float,
    val leftRightDelta: Float,
    val lightClass: String,       // normal/dark/backlight/glare/uneven/night
    // 在场
    val atDesk: Boolean,
    val continuousSittingMs: Long = 0L,
    val offScreenRatio: Float,    // 视线离开屏幕占比
    val headStability: Float,
    // 算法判定层（阈值归 R4）
    val distanceBand: String,     // normal / near / veryNear
    val postureEvent: String,     // none / headDown / leaningForward / shoulderTilt
    val postureEvents: List<String> = emptyList(),
    val upperBodyForwardDeg: Float = 0f,
    val upperBodySideDeg: Float = 0f,
    val upperBodyVectorAngleDeg: Float = 0f,
    val upperBodyShoulderTiltDeg: Float = 0f,
    val upperBodyForwardValid: Boolean = false,
    val upperBodyShoulderTiltValid: Boolean = false,
    val upperBodyGeometry: UpperBodyGeometry? = null,
    val attentionState: String = "unknown",
    val unknownReason: UnknownReason? = null,
    val drowsiness: String,       // none / mild / moderate / severe
    val state: FusionState,       // 六态融合输出
    // 调试遥测：不参与业务判定，供端侧姿态调试小窗显示
    val postureConfidence: Float = 0f,
    val eyeSignalValid: Boolean = false,
    val mouthSignalValid: Boolean = false,
    val poseFps: Float = 0f,
    val poseBackend: String = "lite",
    val earShoulderLeanDeg: Float? = null,
    val noseShoulderDropRatio: Float? = null,
    val shoulderWidthMeters: Float? = null,
    val poseQuality: String = "unknown",
    val poseDiagnostics: PoseDiagnostics = PoseDiagnostics(),
    val objects: List<VisionObject> = emptyList(),
    val objectDetectorAvailable: Boolean = false,
    val phoneRiskEvidence: Boolean = false,
    val hybridFeatures: HybridRawFeatures? = null,
    val trainingFeatures: TrainingRawFeatures? = null,
    val primaryIdentityObservation: PrimaryIdentityObservation? = null,
    val identityFilter: IdentityFilterTelemetry = IdentityFilterTelemetry(),
    // X82 调试遥测：第二校准点（读写姿势，未录为 null）与当前脸部尺度/基线脸部尺度（无基线或无脸为 0）
    val baselineStudyPosture: StudyPosture? = null,
    val baselineForwardDeg: Float? = null,
    val faceScaleRatio: Float = 0f,
)
