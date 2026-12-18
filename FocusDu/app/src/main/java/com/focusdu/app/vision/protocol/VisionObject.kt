package com.focusdu.app.vision.protocol

enum class PersonRole { PRIMARY, BACKGROUND, PENDING }

/**
 * Detected object in normalized input-image coordinates.
 * Coordinates are clipped to 0..1 and are independent of the preview's FIT_CENTER scaling.
 */
data class VisionObject(
    val label: String,
    val score: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val atMs: Long,
    val personId: Int? = null,
    val role: PersonRole = PersonRole.PENDING,
)
