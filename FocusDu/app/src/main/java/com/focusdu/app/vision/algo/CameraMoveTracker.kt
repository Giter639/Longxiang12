package com.focusdu.app.vision.algo

/**
 * Turns the camera frame movement flag into one settled camera-moved event.
 *
 * A move is only considered during an active focus round and only when a personal baseline
 * exists. After the last moving frame the camera must remain stable for [Config.settleMs]
 * before the event is emitted, preventing movement while the user is still repositioning from
 * producing an early alert.
 *
 * X55: starting a round always means the user has just touched the phone, so relocation within
 * [Config.startGraceMs] of the first in-focus frame is ignored. The grace restarts after
 * [reset], because recalibrating mid-round is another touch.
 */
class CameraMoveTracker(
    private val config: Config = Config(),
) {
    data class Config(
        val settleMs: Long = 2_000L,
        val startGraceMs: Long = 5_000L,
    )

    private var focusSinceMs = UNSET
    private var sawMovement = false
    private var stableSinceMs = UNSET
    private var emitted = false

    fun update(
        tsMs: Long,
        isCameraRelocated: Boolean,
        inFocus: Boolean,
        hasBaseline: Boolean,
    ): Boolean {
        if (!inFocus || !hasBaseline) {
            reset()
            return false
        }
        if (focusSinceMs == UNSET) focusSinceMs = tsMs
        if (isCameraRelocated) {
            if (tsMs - focusSinceMs >= config.startGraceMs) {
                sawMovement = true
                stableSinceMs = UNSET
            }
            return false
        }
        if (!sawMovement || emitted) return false
        if (stableSinceMs == UNSET) stableSinceMs = tsMs
        if (tsMs - stableSinceMs < config.settleMs) return false
        emitted = true
        return true
    }

    fun reset() {
        focusSinceMs = UNSET
        sawMovement = false
        stableSinceMs = UNSET
        emitted = false
    }

    private companion object {
        const val UNSET = -1L
    }
}
