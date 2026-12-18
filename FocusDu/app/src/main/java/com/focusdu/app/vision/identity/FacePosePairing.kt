package com.focusdu.app.vision.identity

import kotlin.math.abs
import kotlin.math.hypot

enum class PairStatus { OFF, MATCHED, NO_FACE, NO_POSE, INSUFFICIENT, CONFLICT, AMBIGUOUS }

/** 只比较同一相机坐标系内的候选。index 是各自模型的原始序号，两个模型的序号无对应关系。 */
object FacePosePairing {
    data class Face(
        val index: Int,
        val nose: Point2,
        val earA: Point2,
        val earB: Point2,
        val width: Float,
        val height: Float,
    )

    data class Pose(val index: Int, val points: List<KeyPoint>)
    data class Result(val status: PairStatus, val poseIndex: Int? = null)

    // 距离以脸宽/脸高为单位。双向都需领先次优配对，避免两人靠近时靠返回顺序决定归属。
    private const val MIN_MARGIN = 0.09f
    private const val MAX_ERROR = 0.38f

    fun select(faceIndex: Int?, faces: List<Face>, poses: List<Pose>): Result {
        val face = faces.firstOrNull { it.index == faceIndex } ?: return Result(PairStatus.NO_FACE)
        if (poses.isEmpty()) return Result(PairStatus.NO_POSE)

        val costs = poses.mapNotNull { pose -> cost(face, pose)?.let { pose to it } }
        val (best, error) = costs.minByOrNull { it.second } ?: return Result(PairStatus.INSUFFICIENT)
        if (!error.isFinite() || error > MAX_ERROR) return Result(PairStatus.CONFLICT)
        if (costs.any { (pose, other) -> pose !== best && other <= error + MIN_MARGIN }) {
            return Result(PairStatus.AMBIGUOUS)
        }
        for (other in faces) {
            if (other === face) continue
            val reverseError = cost(other, best) ?: continue
            if (reverseError <= error + MIN_MARGIN) return Result(PairStatus.AMBIGUOUS)
        }
        return Result(PairStatus.MATCHED, best.index)
    }

    private fun Pose.point(index: Int): KeyPoint? = points.getOrNull(index)?.takeIf {
        it.confidence in BodyAnchorMapper.MIN_SHOULDER_CONFIDENCE..1f && it.x.isFinite() && it.y.isFinite()
    }

    /** null 表示缺少证据，无穷大表示有证据但几何冲突。肩点可在画面外，保留模型的原始投影。 */
    private fun cost(face: Face, pose: Pose): Float? {
        if (!face.width.isFinite() || !face.height.isFinite() || face.width <= 0f || face.height <= 0f ||
            !face.nose.valid() || !face.earA.valid() || !face.earB.valid()
        ) return null
        val nose = pose.point(0) ?: return null
        val left = pose.point(BodyAnchorMapper.LEFT_SHOULDER) ?: return null
        val right = pose.point(BodyAnchorMapper.RIGHT_SHOULDER) ?: return null
        fun distance(point: KeyPoint, target: Point2): Float =
            hypot((point.x - target.x) / face.width, (point.y - target.y) / face.height)

        val noseError = distance(nose, face.nose)
        if (noseError > 0.36f) return Float.POSITIVE_INFINITY
        val span = abs(left.x - right.x) / face.width
        val offset = abs((left.x + right.x) - (face.earA.x + face.earB.x)) / (2f * face.width)
        val drop = ((left.y + right.y) - (face.earA.y + face.earB.y)) / (2f * face.height)
        if (span !in 0.35f..4.5f || offset > 1.05f || drop !in -0.15f..2.1f) return Float.POSITIVE_INFINITY

        // 234/454 是耳旁轮廓近似点。两耳同时可见时要求一对一，单耳时允许侧面机位。
        val a = pose.point(7)
        val b = pose.point(8)
        val earError = if (a != null && b != null) {
            minOf(
                maxOf(distance(a, face.earA), distance(b, face.earB)),
                maxOf(distance(a, face.earB), distance(b, face.earA)),
            )
        } else {
            val ear = a ?: b
            if (ear != null) {
                minOf(distance(ear, face.earA), distance(ear, face.earB))
            } else {
                // 双耳被遮挡时仍允许 X70 独立肩线，但要求鼻点、肩中点更吻合，并为缺失证据加代价。
                if (noseError > 0.18f || offset > 0.65f || drop < 0f) return null
                0.35f
            }
        }
        if (earError > 0.55f) return Float.POSITIVE_INFINITY
        val shoulderError = offset + abs(drop - 0.8f) * 0.5f
        return 0.6f * noseError + 0.28f * earError + 0.12f * shoulderError
    }

    private fun Point2.valid() = x.isFinite() && y.isFinite()
}
