package com.focusdu.app.vision

import com.google.mediapipe.tasks.components.containers.Landmark
import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics
import com.focusdu.app.vision.protocol.PoseKeyPoint
import com.focusdu.app.vision.protocol.PoseKeyPointState
import com.focusdu.app.vision.protocol.PoseVector3
import com.focusdu.app.vision.protocol.UpperBodyGeometry
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * MediaPipe Pose world landmarks -> body posture features.
 *
 * Pose is used only for torso/shoulder geometry. Eye and mouth signals still come from FaceLandmarker,
 * so this mapper has no Android dependency and can be covered by JVM tests.
 */
object PosePostureMapper {
    const val MIN_LANDMARK_CONFIDENCE = 0.35f
    const val IDX_LEFT_SHOULDER = 11
    const val IDX_RIGHT_SHOULDER = 12
    const val IDX_LEFT_HIP = 23
    const val IDX_RIGHT_HIP = 24
    const val IDX_LEFT_EYE = 2
    const val IDX_RIGHT_EYE = 5
    const val IDX_LEFT_EAR = 7
    const val IDX_RIGHT_EAR = 8
    const val IDX_NOSE = 0

    data class BodyPosture(
        val shoulderTiltDeg: Float,
        val forwardLeanDeg: Float,
        val confidence: Float,
        val earShoulderLeanDeg: Float? = null,
        val noseShoulderDropRatio: Float? = null,
        val shoulderWidthMeters: Float? = null,
        val upperBody: UpperBodyGeometry? = null,
        val hipVisible: Boolean = false,
        val quality: String = "partial",
    )

    fun measure(
        worldLandmarks: List<Landmark>,
        minConfidence: Float = MIN_LANDMARK_CONFIDENCE,
        cameraPlacement: CameraPlacement = CameraPlacement.FRONT,
    ): BodyPosture? {
        if (worldLandmarks.size <= IDX_RIGHT_SHOULDER) return null
        val leftShoulder = worldLandmarks[IDX_LEFT_SHOULDER]
        val rightShoulder = worldLandmarks[IDX_RIGHT_SHOULDER]
        val shoulderConfidence = minOf(landmarkConfidence(leftShoulder), landmarkConfidence(rightShoulder))
        val confidence = shoulderConfidence
        if (confidence < minConfidence) return null

        val shoulderDx = (rightShoulder.x() - leftShoulder.x()).toDouble()
        val shoulderDy = (rightShoulder.y() - leftShoulder.y()).toDouble()
        val shoulderTilt = Math.toDegrees(atan2(abs(shoulderDy), abs(shoulderDx))).toFloat()

        val shoulderMidX = (leftShoulder.x() + rightShoulder.x()) / 2f
        val shoulderMidY = (leftShoulder.y() + rightShoulder.y()) / 2f
        val shoulderMidZ = (leftShoulder.z() + rightShoulder.z()) / 2f
        val shoulderWidth = sqrt(shoulderDx * shoulderDx + shoulderDy * shoulderDy).toFloat()
            .takeIf { it > 1e-4f }
        val earMid = if (cameraPlacement.usesSideView) {
            mirroredEarMid(worldLandmarks, minConfidence, shoulderWidth)
        } else {
            directEarMid(worldLandmarks, minConfidence)
        }
        val torsoLean = if (worldLandmarks.size > IDX_RIGHT_HIP) {
            val leftHip = worldLandmarks[IDX_LEFT_HIP]
            val rightHip = worldLandmarks[IDX_RIGHT_HIP]
            if (minOf(landmarkConfidence(leftHip), landmarkConfidence(rightHip)) >= minConfidence) {
                leanAngle(
                    lowerY = (leftHip.y() + rightHip.y()) / 2f,
                    lowerZ = (leftHip.z() + rightHip.z()) / 2f,
                    upperY = shoulderMidY,
                    upperZ = shoulderMidZ,
                )
            } else {
                null
            }
        } else {
            null
        }
        val neckLean = earMid?.let { ear ->
            leanAngle(
                lowerY = shoulderMidY,
                lowerZ = shoulderMidZ,
                upperY = ear.y,
                upperZ = ear.z,
            )
        }
        val forwardLean = listOfNotNull(torsoLean, neckLean).maxOrNull() ?: 0f
        val nose = worldLandmarks.getOrNull(IDX_NOSE)
        val noseDrop = if (nose != null && landmarkConfidence(nose) >= minConfidence && shoulderWidth != null) {
            ((nose.y() - shoulderMidY) / shoulderWidth).coerceIn(-2f, 2f)
        } else {
            null
        }
        val quality = when {
            torsoLean != null && neckLean != null -> "full"
            torsoLean != null || neckLean != null -> "partial"
            else -> "invalid"
        }
        val shoulderMid = PoseVector3(
            x = shoulderMidX,
            y = shoulderMidY,
            z = shoulderMidZ,
        )
        val shoulderAxis = if (shoulderWidth != null) {
            PoseVector3(
                x = (rightShoulder.x() - leftShoulder.x()).toFloat(),
                y = (rightShoulder.y() - leftShoulder.y()).toFloat(),
                z = (rightShoulder.z() - leftShoulder.z()).toFloat(),
            )
        } else {
            null
        }
        val upperBody = if (shoulderAxis != null && shoulderWidth != null) {
            UpperBodyGeometry(
                earShoulder = earMid?.let { ear ->
                    PoseVector3(
                        x = ear.x - shoulderMid.x,
                        y = ear.y - shoulderMid.y,
                        z = ear.z - shoulderMid.z,
                    )
                },
                shoulderAxis = shoulderAxis,
                shoulderWidthMeters = shoulderWidth,
                earMid = earMid,
                shoulderMid = shoulderMid,
            )
        } else {
            null
        }

        return BodyPosture(
            shoulderTiltDeg = shoulderTilt.coerceIn(0f, 90f),
            forwardLeanDeg = forwardLean.coerceIn(0f, 90f),
            confidence = confidence,
            earShoulderLeanDeg = neckLean,
            noseShoulderDropRatio = noseDrop,
            shoulderWidthMeters = shoulderWidth,
            upperBody = upperBody,
            hipVisible = torsoLean != null,
            quality = quality,
        )
    }

    /** X78：逐点检查上半身判定依赖的 7 个关键点，供调试小窗和 P03 显示具体缺失项。 */
    fun diagnose(
        worldLandmarks: List<Landmark>,
        minConfidence: Float = MIN_LANDMARK_CONFIDENCE,
    ): PoseDiagnostics {
        if (worldLandmarks.isEmpty()) {
            return PoseDiagnostics(status = PoseDiagnosticStatus.NO_PERSON)
        }
        return PoseDiagnostics(
            status = PoseDiagnosticStatus.PERSON_DETECTED,
            keyPoints = PoseKeyPoint.entries.map { keyPoint ->
                val landmark = worldLandmarks.getOrNull(keyPoint.index)
                val confidence = landmark?.let(::landmarkConfidence) ?: 0f
                PoseKeyPointState(
                    keyPoint = keyPoint,
                    confidence = confidence,
                    available = landmark != null && confidence >= minConfidence,
                )
            },
        )
    }

    private fun landmarkConfidence(landmark: Landmark): Float {
        val visibility = landmark.visibility().orElse(1f)
        val presence = landmark.presence().orElse(1f)
        return minOf(visibility, presence).coerceIn(0f, 1f)
    }

    private fun directEarMid(
        worldLandmarks: List<Landmark>,
        minConfidence: Float,
    ): PoseVector3? {
        if (worldLandmarks.size <= IDX_RIGHT_EAR) return null
        val leftEar = worldLandmarks[IDX_LEFT_EAR]
        val rightEar = worldLandmarks[IDX_RIGHT_EAR]
        if (minOf(landmarkConfidence(leftEar), landmarkConfidence(rightEar)) < minConfidence) {
            return null
        }
        return PoseVector3(
            x = (leftEar.x() + rightEar.x()) / 2f,
            y = (leftEar.y() + rightEar.y()) / 2f,
            z = (leftEar.z() + rightEar.z()) / 2f,
        )
    }

    /**
     * X71：侧视机位下用双眼确定头部左右对称轴，再把可见耳朵镜像到另一侧，
     * 取两耳中点作为 earMid。相比直接拿眼睛中点替代耳朵，它保留了原 earMid 的几何语义。
     */
    private fun mirroredEarMid(
        worldLandmarks: List<Landmark>,
        minConfidence: Float,
        shoulderWidth: Float?,
    ): PoseVector3? {
        if (worldLandmarks.size <= maxOf(IDX_RIGHT_EAR, IDX_RIGHT_EYE)) return null
        val leftEye = worldLandmarks[IDX_LEFT_EYE]
        val rightEye = worldLandmarks[IDX_RIGHT_EYE]
        if (minOf(landmarkConfidence(leftEye), landmarkConfidence(rightEye)) < minConfidence) {
            return null
        }
        val visibleEar = listOf(
            worldLandmarks[IDX_LEFT_EAR],
            worldLandmarks[IDX_RIGHT_EAR],
        ).filter { landmarkConfidence(it) >= minConfidence }
            .maxByOrNull(::landmarkConfidence)
            ?: return null

        val eyeMidX = (leftEye.x() + rightEye.x()) / 2f
        val eyeMidY = (leftEye.y() + rightEye.y()) / 2f
        val eyeMidZ = (leftEye.z() + rightEye.z()) / 2f
        val axisX = (rightEye.x() - leftEye.x()).toFloat()
        val axisY = (rightEye.y() - leftEye.y()).toFloat()
        val axisZ = (rightEye.z() - leftEye.z()).toFloat()
        val axisLength = sqrt(axisX * axisX + axisY * axisY + axisZ * axisZ)
        if (axisLength <= 1e-4f) return null
        val ux = axisX / axisLength
        val uy = axisY / axisLength
        val uz = axisZ / axisLength

        val vx = visibleEar.x() - eyeMidX
        val vy = visibleEar.y() - eyeMidY
        val vz = visibleEar.z() - eyeMidZ
        val projection = vx * ux + vy * uy + vz * uz
        val earDistance = 2f * abs(projection)
        if (earDistance < 0.04f) return null
        if (shoulderWidth != null && shoulderWidth > 1e-4f) {
            val ratio = earDistance / shoulderWidth
            if (ratio !in 0.15f..0.90f) return null
        } else if (earDistance > 0.35f) {
            return null
        }

        val mirrorX = visibleEar.x() - 2f * projection * ux
        val mirrorY = visibleEar.y() - 2f * projection * uy
        val mirrorZ = visibleEar.z() - 2f * projection * uz
        return PoseVector3(
            x = (visibleEar.x() + mirrorX) / 2f,
            y = (visibleEar.y() + mirrorY) / 2f,
            z = (visibleEar.z() + mirrorZ) / 2f,
        )
    }

    private fun leanAngle(lowerY: Float, lowerZ: Float, upperY: Float, upperZ: Float): Float {
        val vertical = abs((lowerY - upperY).toDouble())
        val depth = abs((upperZ - lowerZ).toDouble())
        return Math.toDegrees(atan2(depth, vertical)).toFloat().coerceIn(0f, 90f)
    }
}
