package com.focusdu.app.vision.algo

import com.focusdu.app.vision.protocol.PoseVector3
import com.focusdu.app.vision.protocol.UpperBodyGeometry
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Calculates signed upper-body forward/side changes relative to the P03 calibration geometry.
 *
 * Hips are usually outside a desk-camera frame, so this deliberately uses the visible
 * ear-shoulder segment. The result is an upper-body proxy, not a full hip-to-shoulder angle.
 */
object UpperBodyLeanAnalyzer {
    data class Baseline(
        val upX: Float,
        val upY: Float,
        val upZ: Float,
        val sideX: Float,
        val sideY: Float,
        val sideZ: Float,
        val forwardX: Float,
        val forwardY: Float,
        val forwardZ: Float,
        val shoulderWidthMeters: Float,
        val shoulderTiltDeg: Float,
    )

    data class Result(
        val forwardDeg: Float = 0f,
        val sideDeg: Float = 0f,
        val vectorAngleDeg: Float = 0f,
        val shoulderTiltDeg: Float = 0f,
        val forwardValid: Boolean = false,
        val shoulderTiltValid: Boolean = false,
    )

    fun createBaseline(samples: List<UpperBodyGeometry>): Baseline? {
        val valid = samples.filter { geometry ->
            geometry.earShoulder?.let(::length)?.let { it > EPSILON } == true &&
                length(geometry.shoulderAxis) > EPSILON &&
                geometry.shoulderWidthMeters > EPSILON
        }
        if (valid.isEmpty()) return null
        val up = PoseVector3(
            median(valid.mapNotNull { it.earShoulder?.x }),
            median(valid.mapNotNull { it.earShoulder?.y }),
            median(valid.mapNotNull { it.earShoulder?.z }),
        ).normalized() ?: return null
        val rawSide = PoseVector3(
            median(valid.map { it.shoulderAxis.x }),
            median(valid.map { it.shoulderAxis.y }),
            median(valid.map { it.shoulderAxis.z }),
        )
        val rawSideUnit = rawSide.normalized() ?: return null
        val side = rawSide.minus(up.scale(rawSide.dot(up))).normalized() ?: return null
        val forward = side.cross(up).normalized() ?: return null
        return Baseline(
            upX = up.x,
            upY = up.y,
            upZ = up.z,
            sideX = side.x,
            sideY = side.y,
            sideZ = side.z,
            forwardX = forward.x,
            forwardY = forward.y,
            forwardZ = forward.z,
            shoulderWidthMeters = median(valid.map { it.shoulderWidthMeters }),
            shoulderTiltDeg = signedShoulderTiltDeg(rawSideUnit, up, side, forward),
        )
    }

    fun measure(
        current: UpperBodyGeometry,
        baseline: Baseline?,
    ): Result {
        if (baseline == null) return Result()
        val baselineUp = PoseVector3(baseline.upX, baseline.upY, baseline.upZ)
        val side = PoseVector3(baseline.sideX, baseline.sideY, baseline.sideZ)
        val forward = PoseVector3(baseline.forwardX, baseline.forwardY, baseline.forwardZ)
        val shoulderTiltDeg = current.shoulderAxis.normalized()?.let { currentShoulderAxis ->
            signedShoulderTiltDeg(
                currentShoulderAxis,
                baselineUp,
                side,
                forward,
            ) - baseline.shoulderTiltDeg
        }
        val currentUp = current.earShoulder?.normalized()
        val upComponent = currentUp?.dot(baselineUp) ?: 0f
        val forwardUp = currentUp?.takeIf { upComponent > 0f }
        val forwardDeg = forwardUp?.let { up ->
            Math.toDegrees(atan2(-up.dot(forward), upComponent).toDouble()).toFloat()
        } ?: 0f
        val sideDeg = forwardUp?.let { up ->
            Math.toDegrees(atan2(up.dot(side), upComponent).toDouble()).toFloat()
        } ?: 0f
        val vectorAngle = forwardUp?.let { up ->
            Math.toDegrees(acos(up.dot(baselineUp).coerceIn(-1f, 1f).toDouble())).toFloat()
        } ?: 0f
        val forwardValid = forwardUp != null
        return Result(
            forwardDeg = forwardDeg,
            sideDeg = sideDeg,
            vectorAngleDeg = vectorAngle,
            shoulderTiltDeg = shoulderTiltDeg ?: 0f,
            forwardValid = forwardValid,
            shoulderTiltValid = shoulderTiltDeg != null,
        )
    }

    fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2f
        }
    }

    private fun length(vector: PoseVector3): Float =
        sqrt(vector.x * vector.x + vector.y * vector.y + vector.z * vector.z)

    private fun PoseVector3.normalized(): PoseVector3? {
        val len = length(this)
        return if (len <= EPSILON) null else scale(1f / len)
    }

    private fun PoseVector3.scale(value: Float) = PoseVector3(x * value, y * value, z * value)
    private fun PoseVector3.minus(other: PoseVector3) =
        PoseVector3(x - other.x, y - other.y, z - other.z)

    private fun PoseVector3.dot(other: PoseVector3): Float =
        x * other.x + y * other.y + z * other.z

    private fun PoseVector3.cross(other: PoseVector3) = PoseVector3(
        x = y * other.z - z * other.y,
        y = z * other.x - x * other.z,
        z = x * other.y - y * other.x,
    )

    private fun signedShoulderTiltDeg(
        shoulderAxis: PoseVector3,
        up: PoseVector3,
        side: PoseVector3,
        forward: PoseVector3,
    ): Float {
        val vertical = shoulderAxis.dot(up)
        val horizontal = sqrt(
            shoulderAxis.dot(side) * shoulderAxis.dot(side) +
                shoulderAxis.dot(forward) * shoulderAxis.dot(forward),
        )
        return Math.toDegrees(atan2(vertical, horizontal).toDouble()).toFloat()
    }

    private const val EPSILON = 1e-5f
}
