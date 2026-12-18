package com.focusdu.app.ui.common

import android.content.Context
import com.focusdu.app.R
import com.focusdu.app.vision.protocol.PoseDiagnosticStatus
import com.focusdu.app.vision.protocol.PoseDiagnostics
import com.focusdu.app.vision.protocol.PoseKeyPoint

internal fun poseDiagnosticLines(
    context: Context,
    backend: String,
    diagnostics: PoseDiagnostics,
): List<String> {
    when (backend.lowercase()) {
        "unavailable" -> return listOf(context.getString(R.string.pose_diag_unavailable))
        "mock" -> return listOf(context.getString(R.string.pose_diag_mock))
    }
    return when (diagnostics.status) {
        PoseDiagnosticStatus.NO_RESULT -> listOf(context.getString(R.string.pose_diag_no_result))
        PoseDiagnosticStatus.NO_PERSON -> listOf(context.getString(R.string.pose_diag_no_person))
        PoseDiagnosticStatus.SCENE_NO_PERSON -> listOf(
            context.getString(R.string.pose_diag_scene_no_person),
        )

        PoseDiagnosticStatus.HOLDING_LAST -> buildList {
            if (diagnostics.keyPoints.isNotEmpty()) add(posePointsLine(context, diagnostics))
            add(context.getString(R.string.pose_diag_holding_last))
        }

        PoseDiagnosticStatus.PERSON_DETECTED -> if (diagnostics.keyPoints.isEmpty()) {
            listOf(context.getString(R.string.pose_diag_no_result))
        } else {
            listOf(
                posePointsLine(context, diagnostics),
                context.getString(
                    R.string.pose_diag_missing_fmt,
                    poseMissingPointsText(context, diagnostics),
                ),
            )
        }
    }
}

private fun posePointsLine(context: Context, diagnostics: PoseDiagnostics): String =
    context.getString(
        R.string.pose_diag_points_fmt,
        diagnostics.keyPoints.joinToString(" · ") { state ->
            context.getString(
                R.string.pose_diag_point_fmt,
                poseKeyPointLabel(context, state.keyPoint),
                state.keyPoint.index,
                state.confidence,
            )
        },
    )

private fun poseMissingPointsText(context: Context, diagnostics: PoseDiagnostics): String =
    diagnostics.missingPoints.takeIf { it.isNotEmpty() }
        ?.joinToString("、") { state ->
            context.getString(
                R.string.pose_diag_missing_item_fmt,
                poseKeyPointLabel(context, state.keyPoint),
                state.keyPoint.index,
                state.confidence,
            )
        }
        ?: context.getString(R.string.pose_diag_none)

private fun poseKeyPointLabel(context: Context, point: PoseKeyPoint): String = context.getString(
    when (point) {
        PoseKeyPoint.NOSE -> R.string.pose_diag_point_nose
        PoseKeyPoint.LEFT_EYE -> R.string.pose_diag_point_left_eye
        PoseKeyPoint.RIGHT_EYE -> R.string.pose_diag_point_right_eye
        PoseKeyPoint.LEFT_EAR -> R.string.pose_diag_point_left_ear
        PoseKeyPoint.RIGHT_EAR -> R.string.pose_diag_point_right_ear
        PoseKeyPoint.LEFT_SHOULDER -> R.string.pose_diag_point_left_shoulder
        PoseKeyPoint.RIGHT_SHOULDER -> R.string.pose_diag_point_right_shoulder
    },
)
