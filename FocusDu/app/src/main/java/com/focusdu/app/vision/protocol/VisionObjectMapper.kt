package com.focusdu.app.vision.protocol

/**
 * Pure mapping helpers for EfficientDet detections.
 *
 * MediaPipe returns pixel boxes, while both overlays and HUD consumers use normalized
 * coordinates. Keeping clipping, sorting and mirroring here makes the data path testable
 * without loading native inference libraries.
 */
object VisionObjectMapper {
    fun fromPixelBox(
        label: String,
        score: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        inputWidth: Int,
        inputHeight: Int,
        atMs: Long,
    ): VisionObject? {
        if (inputWidth <= 0 || inputHeight <= 0) return null
        val normalizedLeft = (left / inputWidth).coerceIn(0f, 1f)
        val normalizedTop = (top / inputHeight).coerceIn(0f, 1f)
        val normalizedRight = (right / inputWidth).coerceIn(0f, 1f)
        val normalizedBottom = (bottom / inputHeight).coerceIn(0f, 1f)
        if (normalizedRight <= normalizedLeft || normalizedBottom <= normalizedTop) return null
        return VisionObject(
            label = label.trim().lowercase().ifBlank { "object" },
            score = score.coerceIn(0f, 1f),
            left = normalizedLeft,
            top = normalizedTop,
            right = normalizedRight,
            bottom = normalizedBottom,
            atMs = atMs,
        )
    }

    fun sortForDebug(items: List<VisionObject>): List<VisionObject> = items.sortedWith(
        compareByDescending<VisionObject> { priority(it.label) }
            .thenByDescending { it.score },
    )

    fun mirrorHorizontally(item: VisionObject): VisionObject = item.copy(
        left = 1f - item.right,
        right = 1f - item.left,
    )

    private fun priority(label: String): Int = when (label.lowercase()) {
        "person" -> 2
        "cell phone" -> 1
        else -> 0
    }
}
