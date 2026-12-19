package com.focusdu.app.vision.algo

import kotlin.math.max

/**
 * X82：趴着判定器。
 *
 * 趴桌时人脸和身体常同时离开画面，原有逻辑会判「离开」。本判定器要求「在桌证据」
 * （最近几秒仍看到过人/身体）加上头部俯仰极低或上身前倾超限，连续保持 [Config.minHoldMs]
 * 才输出趴着，避免把真离开误判成趴着。有状态，按帧驱动。
 */
class PastingDetector(config: Config = Config()) {
    data class Config(
        val minHoldMs: Long = 1_200L,
        /** 相对校准零点的俯仰角超过该值视为「头部极低」 */
        val minPitchRelDeg: Float = 55f,
        /** 上身前倾角超过该值视为「躯干趴下」 */
        val minForwardLeanDeg: Float = 45f,
    )

    private val cfg = config
    private var sinceMs: Long? = null
    private var active = false

    fun update(
        tsMs: Long,
        deskEvidence: Boolean,
        relativePitchDeg: Float,
        forwardLeanDeg: Float,
        headDownEnterDeg: Float,
    ): Boolean {
        val lowPitch = relativePitchDeg.isFinite() &&
            relativePitchDeg >= max(cfg.minPitchRelDeg, headDownEnterDeg)
        val bigLean = forwardLeanDeg.isFinite() && forwardLeanDeg >= cfg.minForwardLeanDeg
        if (!deskEvidence || (!lowPitch && !bigLean)) {
            reset()
            return false
        }
        val since = sinceMs ?: tsMs.also { sinceMs = it }
        if (tsMs - since >= cfg.minHoldMs) active = true
        return active
    }

    fun reset() {
        sinceMs = null
        active = false
    }
}