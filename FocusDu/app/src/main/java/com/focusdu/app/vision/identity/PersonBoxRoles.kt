package com.focusdu.app.vision.identity

import com.focusdu.app.vision.protocol.PersonRole
import com.focusdu.app.vision.protocol.VisionObject

/** Only label a unique person box. Detector order and scores do not carry identity. */
internal object PersonBoxRoles {
    fun assign(
        objects: List<VisionObject>,
        telemetry: IdentityFilterTelemetry,
        nose: Point2?,
        pose: List<KeyPoint>,
        otherFaces: List<Point2>,
    ): List<VisionObject> {
        val people = objects.indices.filter { objects[it].label.equals("person", ignoreCase = true) }
        if (people.isEmpty()) return objects
        // X83：只有状态机锁定主用户时才允许出现绿色 PRIMARY；待确认/无证据一律 PENDING 冻结。
        if (!telemetry.enabled || telemetry.state != PrimaryIdentityStates.PRIMARY_LOCKED) {
            var pendingId = 0
            return objects.mapIndexed { i, obj ->
                if (i in people) obj.copy(personId = ++pendingId, role = PersonRole.PENDING) else obj
            }
        }
        val reliable = when (telemetry.pairing) {
            PairStatus.MATCHED -> telemetry.faceAccepted && telemetry.bodyAccepted
            PairStatus.NO_POSE -> telemetry.faceAccepted
            PairStatus.NO_FACE -> telemetry.bodyAccepted
            else -> false
        }
        fun point(i: Int) = pose.getOrNull(i)?.takeIf { it.confidence >= 0.5f }?.let { Point2(it.x, it.y) }
        val shoulders = listOfNotNull(point(11), point(12)).filter { it.x in 0f..1f && it.y in 0f..1f }
        val head = if (telemetry.faceAccepted) nose else point(0)
        val anchors = listOfNotNull(head) + shoulders
        val candidates = if (!reliable || anchors.isEmpty()) emptyList() else people.filter { i ->
            anchors.all { objects[i].contains(it) }
        }
        val primary = candidates.singleOrNull()?.takeUnless { i -> otherFaces.any { objects[i].contains(it) } }
        var id = 0
        return objects.mapIndexed { i, obj ->
            if (i !in people) return@mapIndexed obj
            val role = when {
                primary == null -> PersonRole.PENDING
                primary == i -> PersonRole.PRIMARY
                head != null && obj.contains(head) -> PersonRole.PENDING
                else -> PersonRole.BACKGROUND
            }
            obj.copy(personId = ++id, role = role)
        }
    }

    private fun VisionObject.contains(point: Point2): Boolean = point.x in left..right && point.y in top..bottom
}
