package com.focusdu.app.vision.algo

import com.focusdu.app.vision.StudyPosture
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * X82：按个人校准结果推导姿态/注意力的有效阈值。
 *
 * 只有一个校准点时，头比校准零点低 20° 就算低头。但校准零点是「正对手机」的姿势，
 * 平时读写本来就低 30°～40°（真机实测 37°～41°），于是整段写作业都被判低头。
 * 录了第二校准点（读写姿势）后：低头线落到读写姿势以下再留 [HEAD_DOWN_MARGIN_DEG]，
 * 前倾、肩线同理；正常区随之延伸到读写姿势，偏航参考平滑过渡到读写姿势的偏航。
 *
 * 读写姿势没有明显低于零点（或没录）时全部沿用默认阈值，行为与单点校准完全一致。
 * 若第二步没采到前倾角（forwardDeg == null）或采到明显偏小的异常值，前倾线按读写俯仰落差
 * 估算并施加「不低于低头线 0.6 倍」的相对下限，避免写作业被误判前倾。
 * 纯函数，无状态；引擎按基线重建判定器，调试小窗用同一函数显示当前生效的阈值。
 */
object StudyPostureThresholds {

    /** 读写姿势至少比第一零点低这么多度才采用，否则视为「没录」 */
    const val MIN_PITCH_DROP_DEG = 10f

    /** 读写姿势再夸张，低头线最多也只下移到这个角度，保证低头提醒还触发得了 */
    const val MAX_PITCH_DROP_DEG = 45f

    const val HEAD_DOWN_MARGIN_DEG = 12f
    const val LEAN_MARGIN_DEG = 8f
    const val SHOULDER_TILT_MARGIN_DEG = 5f

    /** 没采到读写姿势前倾角时，用读写俯仰落差 × 该系数估算前倾进入线下限 */
    const val LEAN_ESTIMATE_RATIO = 0.6f

    /** 估算前倾进入线的最低角度，覆盖写字姿势 15°～30° 的自然前倾 */
    const val LEAN_ESTIMATE_MIN_DEG = 30f

    /** 实测读写前倾角至少比坐正前倾大这么多度才算有效，明显偏小视为采集异常 */
    const val MIN_FORWARD_VALID_MARGIN_DEG = 10f

    /** 前倾进入线相对低头线的下限比例，防止偏小的实测前倾把阈值拉塌 */
    const val LEAN_RELATIVE_FLOOR_RATIO = 0.6f

    /** 录了读写姿势后，坐直时允许比零点再高这么多度（实测坐直平视比「正对手机」高 4°～11°） */
    const val NORMAL_PITCH_MIN_DEG = -15f

    /** 前倾进入线的来源，调试小窗据此区分默认、读写实测与俯仰落差估算 */
    enum class LeanSource { DEFAULT, STUDY_VALUE, PITCH_ESTIMATE }

    data class Zones(
        val posture: PostureDetector.Config,
        val attention: AttentionStateTracker.Config,
        val faceLossMinPitchDeg: Float,
        /** 读写姿势俯仰相对零点低了多少度；未采用时为 0 */
        val studyPitchRelDeg: Float,
        /** 是否采用了读写姿势 */
        val adopted: Boolean,
        /** 前倾进入线的来源：默认 / 读写实测 / 俯仰落差估算 */
        val leanForwardSource: LeanSource = LeanSource.DEFAULT,
    )

    fun isStudyPostureLower(studyPitchDeg: Float, baselinePitchDeg: Float): Boolean =
        AngleNormalizer.deltaDegrees(studyPitchDeg, baselinePitchDeg) >= MIN_PITCH_DROP_DEG

    fun zones(
        baselinePitchDeg: Float?,
        baselineYawDeg: Float?,
        study: StudyPosture?,
        baselineForwardDeg: Float? = null,
    ): Zones {
        val postureDefaults = PostureDetector.Config()
        val attentionDefaults = AttentionStateTracker.Config()
        if (baselinePitchDeg == null || study == null ||
            !isStudyPostureLower(study.pitchDeg, baselinePitchDeg)
        ) {
            return Zones(
                posture = postureDefaults,
                attention = attentionDefaults,
                faceLossMinPitchDeg = FaceLossHeadDownTracker.Config().minObservedPitchDeg,
                studyPitchRelDeg = 0f,
                adopted = false,
                leanForwardSource = LeanSource.DEFAULT,
            )
        }
        val studyPitch = min(
            AngleNormalizer.deltaDegrees(study.pitchDeg, baselinePitchDeg),
            MAX_PITCH_DROP_DEG,
        )
        val headDownEnter = max(postureDefaults.headDownEnterDeg, studyPitch + HEAD_DOWN_MARGIN_DEG)
        val studyLean = study.forwardDeg?.takeIf { it.isFinite() }
        val minValidForward = baselineForwardDeg?.takeIf { it.isFinite() }
            ?.let { it + MIN_FORWARD_VALID_MARGIN_DEG }
        val leanEnter: Float
        val leanSource: LeanSource
        if (studyLean != null && (minValidForward == null || studyLean >= minValidForward)) {
            leanEnter = max(postureDefaults.leanForwardEnterDeg, studyLean + LEAN_MARGIN_DEG)
            leanSource = LeanSource.STUDY_VALUE
        } else {
            // 第二步没采到前倾角（或采到明显偏小的异常值）时，写字姿势本身前倾 15°～30°，
            // 默认 15° 必误报；按读写俯仰落差估算下界（真机 39.4° → 30°），并夹在 [默认值, 低头线] 内。
            val estimate = max(LEAN_ESTIMATE_MIN_DEG, studyPitch * LEAN_ESTIMATE_RATIO)
            leanEnter = min(headDownEnter, estimate).coerceAtLeast(postureDefaults.leanForwardEnterDeg)
            leanSource = LeanSource.PITCH_ESTIMATE
        }
        // 相对下限：前倾线不得低于低头线的 0.6 倍，防止实测前倾偏小导致阈值塌陷
        val effectiveLean = max(leanEnter, headDownEnter * LEAN_RELATIVE_FLOOR_RATIO)
            .coerceAtMost(headDownEnter)
        val studyTilt = study.shoulderTiltDeg?.takeIf { it.isFinite() }?.let(::abs) ?: 0f
        val tiltEnter = max(postureDefaults.shoulderTiltEnterDeg, studyTilt + SHOULDER_TILT_MARGIN_DEG)
        val studyYaw = if (baselineYawDeg == null) {
            0f
        } else {
            AngleNormalizer.deltaDegrees(study.yawDeg, baselineYawDeg)
        }
        return Zones(
            posture = PostureDetector.Config(
                headDownEnterDeg = headDownEnter,
                headDownExitDeg = headDownEnter - postureDefaults.headDownHysteresisDeg,
                leanForwardEnterDeg = effectiveLean,
                leanForwardExitDeg = effectiveLean - postureDefaults.leanForwardHysteresisDeg,
                shoulderTiltEnterDeg = tiltEnter,
                shoulderTiltExitDeg = tiltEnter - postureDefaults.shoulderTiltHysteresisDeg,
            ),
            attention = AttentionStateTracker.Config(
                normalPitchMinDeg = NORMAL_PITCH_MIN_DEG,
                normalPitchMaxDeg = headDownEnter,
                studyPitchDeg = studyPitch,
                studyYawDeg = studyYaw,
            ),
            faceLossMinPitchDeg = headDownEnter,
            studyPitchRelDeg = studyPitch,
            adopted = true,
            leanForwardSource = leanSource,
        )
    }
}
