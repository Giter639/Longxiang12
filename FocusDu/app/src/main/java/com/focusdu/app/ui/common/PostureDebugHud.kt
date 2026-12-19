package com.focusdu.app.ui.common

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.focusdu.app.R
import com.focusdu.app.imu.VisionImuArbiter
import com.focusdu.app.perf.PerformanceSnapshot
import com.focusdu.app.vision.CameraState
import com.focusdu.app.vision.CameraCalibrationStatus
import com.focusdu.app.vision.CameraStatus
import com.focusdu.app.vision.MediaPipeVisionEngine
import com.focusdu.app.vision.PosePostureMapper
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.VisionEngineMode
import com.focusdu.app.vision.algo.DistanceMonitor
import com.focusdu.app.vision.algo.StudyPostureThresholds
import com.focusdu.app.vision.identity.AnchorStatus
import com.focusdu.app.vision.identity.IdentityFilterTelemetry
import com.focusdu.app.vision.identity.PairStatus
import com.focusdu.app.vision.protocol.UnknownReason
import com.focusdu.app.vision.protocol.VisionObject
import com.google.android.material.card.MaterialCardView
import kotlin.math.abs

/** In-app, draggable posture debug HUD. It never uses a system overlay permission. */
class PostureDebugHud(private val activity: Activity) {

    private val density = activity.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop
    private val visionConfig = MediaPipeVisionEngine.Config()

    private val title = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity, R.color.focusdu_ink))
        textSize = 13f
        setPadding(dp(14), dp(11), dp(14), dp(11))
        setBackgroundColor(Color.TRANSPARENT)
        maxWidth = dp(300)
    }

    private val pairing = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity, R.color.focusdu_ink))
        textSize = 12f
        setPadding(dp(14), 0, dp(14), dp(6))
        maxWidth = dp(300)
        visibility = View.GONE
    }

    private val collapsedObjects = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity, R.color.focusdu_ink_secondary))
        textSize = 10.5f
        setLineSpacing(dp(1).toFloat(), 1f)
        setPadding(dp(14), 0, dp(14), dp(11))
        maxWidth = dp(300)
    }

    private val details = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity, R.color.focusdu_ink_secondary))
        textSize = 11f
        setLineSpacing(dp(2).toFloat(), 1f)
        setPadding(dp(14), 0, dp(14), dp(12))
        maxWidth = dp(300)
    }

    // Keep the chosen pair visible when the diagnostics exceed the available height.
    private val detailScroll = object : ScrollView(activity) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val limit = resources.displayMetrics.heightPixels * 2 / 3
            val height = when (MeasureSpec.getMode(heightMeasureSpec)) {
                MeasureSpec.UNSPECIFIED -> limit
                else -> minOf(limit, MeasureSpec.getSize(heightMeasureSpec))
            }
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
        }
    }.apply {
        addView(details)
        visibility = View.GONE
    }

    private val content = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(title)
        addView(pairing)
        addView(collapsedObjects)
        addView(detailScroll)
    }

    private val card = MaterialCardView(activity).apply {
        radius = dp(14).toFloat()
        cardElevation = dp(10).toFloat()
        strokeWidth = dp(1)
        strokeColor = ContextCompat.getColor(activity, R.color.focusdu_primary_tint)
        setCardBackgroundColor(ContextCompat.getColor(activity, R.color.focusdu_card))
        addView(content)
    }

    private val popup = PopupWindow(
        card,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
        false,
    ).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = false
        isFocusable = false
        elevation = dp(10).toFloat()
    }

    private var expanded = false
    private var shown = false
    private var x = dp(12)
    private var y = dp(112)
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    init {
        val touchListener = View.OnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = x
                    startY = y
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                    if (dragging) {
                        x = startX + dx
                        y = startY + dy
                        movePopup()
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        expanded = !expanded
                        applyExpandedVisibility()
                        card.post { clampPosition() }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
        card.setOnTouchListener(touchListener)
        title.setOnTouchListener(touchListener)
        pairing.setOnTouchListener(touchListener)
        collapsedObjects.setOnTouchListener(touchListener)
        details.setOnTouchListener(touchListener)
    }

    private fun applyExpandedVisibility() {
        detailScroll.visibility = if (expanded) View.VISIBLE else View.GONE
        collapsedObjects.visibility = if (expanded) View.GONE else View.VISIBLE
    }

    fun show() {
        if (shown || activity.isFinishing || activity.isDestroyed) return
        shown = true
        activity.window.decorView.post {
            if (!shown || activity.isFinishing || activity.isDestroyed) return@post
            popup.showAtLocation(
                activity.window.decorView,
                Gravity.TOP or Gravity.START,
                x,
                y,
            )
            clampPosition()
        }
    }

    fun hide() {
        shown = false
        if (popup.isShowing) popup.dismiss()
    }

    fun render(
        ui: StateStreamDebouncer.UiState,
        camera: CameraStatus,
        source: String,
        performance: PerformanceSnapshot,
        calibration: CameraCalibrationStatus,
        mode: VisionEngineMode,
    ) {
        val hasFinalSource = camera.state == CameraState.STREAMING || source == VisionImuArbiter.SOURCE_IMU
        val sourceText = if (hasFinalSource) {
            sourceLabel(source)
        } else {
            activity.getString(R.string.debug_hud_source_none)
        }
        val unknownReason = resolveUnknownReason(ui, camera, calibration)
        val stateText = if (unknownReason != null) {
            unknownStateLabel(activity, unknownReason)
        } else if (!hasFinalSource) {
            activity.getString(R.string.debug_hud_source_none)
        } else {
            when (ui) {
                is StateStreamDebouncer.UiState.Live -> ui.stateLabel
                is StateStreamDebouncer.UiState.Interrupted -> ui.lastState?.label
                    ?: activity.getString(R.string.debug_hud_source_none)
                StateStreamDebouncer.UiState.Idle -> activity.getString(R.string.debug_hud_source_none)
            }
        }
        title.text = when {
            !expanded && !hasFinalSource && unknownReason == null ->
                activity.getString(R.string.debug_hud_collapsed_idle)
            expanded -> activity.getString(R.string.debug_hud_title_fmt, stateText, sourceText) +
                " · " + activity.getString(R.string.debug_hud_expand_hint)
            else -> activity.getString(R.string.debug_hud_collapsed_fmt, stateText, sourceText)
        }

        if (ui is StateStreamDebouncer.UiState.Live && camera.state == CameraState.STREAMING) {
            pairing.text = pairingLine(ui.identityFilter)
            pairing.visibility = View.VISIBLE
            collapsedObjects.text = buildCollapsedObjectSummary(ui)
        } else {
            pairing.visibility = View.GONE
            collapsedObjects.text = activity.getString(R.string.debug_hud_scene_waiting)
        }
        details.text = buildDetails(ui, camera, sourceText, performance, mode, calibration, unknownReason)
        applyExpandedVisibility()
        if (shown) card.post { clampPosition() }
    }

    private fun pairingLine(filter: IdentityFilterTelemetry): String = activity.getString(
        R.string.debug_hud_pair_fmt,
        activity.detectionIndex(filter.faceId),
        activity.detectionIndex(filter.poseId),
        activity.getString(
            when (filter.pairing) {
                PairStatus.OFF -> R.string.debug_hud_pair_off
                PairStatus.MATCHED -> R.string.debug_hud_pair_matched
                PairStatus.NO_FACE -> R.string.debug_hud_pair_no_face
                PairStatus.NO_POSE -> R.string.debug_hud_pair_no_pose
                PairStatus.INSUFFICIENT -> R.string.debug_hud_pair_insufficient
                PairStatus.CONFLICT -> R.string.debug_hud_pair_conflict
                PairStatus.AMBIGUOUS -> R.string.debug_hud_pair_ambiguous
            },
        ),
    )

    private fun buildCollapsedObjectSummary(ui: StateStreamDebouncer.UiState.Live): String {
        if (!ui.objectDetectorAvailable) {
            return activity.getString(R.string.debug_hud_scene_unavailable)
        }
        if (ui.objects.isEmpty()) {
            return activity.getString(R.string.debug_hud_scene_empty)
        }
        val visible = ui.objects.take(COLLAPSED_OBJECT_COUNT)
        val summary = visible.joinToString(" · ", transform = ::objectLabel)
        val remaining = ui.objects.size - visible.size
        val scene = if (remaining > 0) {
            activity.getString(R.string.debug_hud_scene_more_fmt, summary, remaining)
        } else {
            activity.getString(R.string.debug_hud_scene_fmt, summary)
        }
        return if (ui.phoneRiskEvidence) {
            scene + "\n" + activity.getString(R.string.debug_hud_phone_risk)
        } else {
            scene
        }
    }

    private fun buildDetails(
        ui: StateStreamDebouncer.UiState,
        camera: CameraStatus,
        sourceText: String,
        performance: PerformanceSnapshot,
        mode: VisionEngineMode,
        calibration: CameraCalibrationStatus,
        unknownReason: UnknownReason?,
    ): CharSequence {
        val lines = mutableListOf<String>()
        if (ui is StateStreamDebouncer.UiState.Live && camera.state == CameraState.STREAMING) {
            lines += activity.getString(
                R.string.debug_hud_status_fmt,
                unknownReason?.let { unknownStateLabel(activity, it) } ?: ui.stateLabel,
            )
            // X82：角度和当前生效的判定线放在最前面——横屏时小窗下半部分会被屏幕底边截掉，关键读数要先看到
            val zones = StudyPostureThresholds.zones(
                baselinePitchDeg = ui.baselineHeadPitchDeg,
                baselineYawDeg = ui.baselineHeadYawDeg,
                study = ui.baselineStudyPosture,
                baselineForwardDeg = ui.baselineForwardDeg,
            )
            val posture = zones.posture
            lines += activity.getString(R.string.debug_hud_source_fmt, sourceText)
            if (ui.baselineCalibrated) {
                lines += activity.getString(
                    R.string.debug_hud_angle_baseline_fmt,
                    ui.baselineHeadPitchDeg ?: 0f,
                    ui.baselineHeadYawDeg ?: 0f,
                )
            } else {
                lines += activity.getString(R.string.debug_hud_angle_uncalibrated)
            }
            if (zones.adopted) {
                lines += activity.getString(
                    R.string.debug_hud_study_baseline_fmt,
                    zones.studyPitchRelDeg,
                    zones.attention.studyYawDeg,
                )
            }
            lines += activity.getString(
                R.string.debug_hud_lean_source_fmt,
                posture.leanForwardEnterDeg,
                posture.leanForwardExitDeg,
                activity.getString(leanSourceLabel(zones.leanForwardSource)),
            )
            lines += activity.getString(
                R.string.debug_hud_pitch_fmt,
                ui.relativeHeadPitchDeg,
                posture.headDownEnterDeg,
                posture.headDownExitDeg,
            )
            lines += activity.getString(
                R.string.debug_hud_yaw_fmt,
                ui.relativeHeadYawDeg,
                visionConfig.lookAwayYawDeg,
            )
            lines += activity.getString(
                R.string.debug_hud_raw_angles_fmt,
                ui.headPitchDeg,
                ui.headYawDeg,
            )
            lines += activity.getString(
                R.string.debug_hud_distance_fmt,
                ui.faceScaleRatio,
                DistanceMonitor.Config().nearEnterRatio,
                DistanceMonitor.Config().veryNearEnterRatio,
            )
            if (ui.upperBodyForwardValid) {
                lines += activity.getString(
                    R.string.debug_hud_forward_fmt,
                    ui.upperBodyForwardDeg,
                    posture.leanForwardEnterDeg,
                    posture.leanForwardExitDeg,
                )
                lines += activity.getString(
                    R.string.debug_hud_upperbody_components_fmt,
                    ui.upperBodyVectorAngleDeg,
                    ui.upperBodySideDeg,
                )
            } else {
                lines += activity.getString(R.string.debug_hud_upperbody_unavailable)
            }
            if (ui.upperBodyShoulderTiltValid) {
                lines += activity.getString(
                    R.string.debug_hud_shoulder_fmt,
                    abs(ui.upperBodyShoulderTiltDeg),
                    posture.shoulderTiltEnterDeg,
                    posture.shoulderTiltExitDeg,
                )
            } else {
                lines += activity.getString(R.string.debug_hud_shoulder_unavailable)
            }
            lines += activity.getString(
                R.string.debug_hud_event_fmt,
                postureEventLabel(ui.postureEvent),
            )
            if (ui.postureEvents.isNotEmpty()) {
                lines += activity.getString(
                    R.string.debug_hud_posture_tags_fmt,
                    ui.postureEvents.joinToString("、", transform = ::postureEventLabel),
                )
            }
            // —— 诊断信息：机位、注意力、身份、目标检测
            lines.addAll(poseDiagnosticLines(activity, ui.poseBackend, ui.poseDiagnostics))
            if (calibration.needsRecalibration && unknownReason != UnknownReason.STALE_CALIBRATION) {
                lines += activity.getString(R.string.camera_calibration_status_moved)
            }
            lines += activity.getString(R.string.debug_hud_attention_fmt, ui.attentionState)
            lines += identityFilterLine(ui.identityFilter)
            if (!ui.objectDetectorAvailable) {
                lines += activity.getString(R.string.debug_hud_scene_unavailable)
            } else if (ui.objects.isEmpty()) {
                lines += activity.getString(R.string.debug_hud_scene_empty)
            } else {
                lines += activity.getString(R.string.debug_hud_objects_title, ui.objects.size)
                ui.objects.forEach { item ->
                    lines += "  ${objectLabel(item)}"
                }
            }
            if (ui.phoneRiskEvidence) {
                lines += activity.getString(R.string.debug_hud_phone_risk)
            }
            lines += activity.getString(
                R.string.debug_hud_face_fmt,
                booleanLabel(ui.facePresent, yesIsValid = false),
            )
            lines += activity.getString(
                R.string.debug_hud_eye_fmt,
                booleanLabel(ui.eyeSignalValid, yesIsValid = true),
            )
            lines += activity.getString(
                R.string.debug_hud_mouth_fmt,
                booleanLabel(ui.mouthSignalValid, yesIsValid = true),
            )
            lines += activity.getString(
                R.string.debug_hud_pose_conf_fmt,
                ui.postureConfidence,
                PosePostureMapper.MIN_LANDMARK_CONFIDENCE,
            )
            lines += activity.getString(
                R.string.debug_hud_pose_backend_fmt,
                ui.poseBackend,
            )
            lines += activity.getString(
                R.string.debug_hud_pose_quality_fmt,
                ui.poseQuality,
            )
            lines += activity.getString(
                R.string.debug_hud_ear_shoulder_fmt,
                metric(ui.earShoulderLeanDeg),
            )
            lines += activity.getString(
                R.string.debug_hud_nose_shoulder_fmt,
                metric(ui.noseShoulderDropRatio),
            )
            lines += activity.getString(
                R.string.debug_hud_shoulder_width_fmt,
                metric(ui.shoulderWidthMeters),
            )
            lines += activity.getString(
                R.string.debug_hud_rate_fmt,
                performance.measuredFps,
                ui.poseFps,
            )
            lines += activity.getString(R.string.debug_hud_mode_fmt, modeLabel(mode))
            val ageSeconds = ((SystemClock.elapsedRealtime() - ui.updatedAtMs).coerceAtLeast(0L)) / 1_000f
            lines += activity.getString(R.string.debug_hud_updated_fmt, ageSeconds)
            lines += activity.getString(R.string.debug_hud_camera_fmt, cameraLabel(camera.state))
        } else {
            val status = if (unknownReason != null) {
                unknownStateLabel(activity, unknownReason)
            } else when (ui) {
                is StateStreamDebouncer.UiState.Interrupted -> activity.getString(
                    R.string.debug_hud_interrupted_fmt,
                    ui.lastState?.label ?: activity.getString(R.string.debug_hud_source_none),
                )

                else -> activity.getString(R.string.debug_hud_waiting)
            }
            lines += status
            lines += activity.getString(R.string.debug_hud_source_fmt, sourceText)
            if (calibration.needsRecalibration && unknownReason != UnknownReason.STALE_CALIBRATION) {
                lines += activity.getString(R.string.camera_calibration_status_moved)
            }
            lines += activity.getString(
                R.string.debug_hud_camera_fmt,
                cameraLabel(camera.state),
            )
            lines += activity.getString(R.string.debug_hud_mode_fmt, modeLabel(mode))
        }
        return lines.joinToString("\n")
    }

    private fun objectLabel(item: VisionObject): String = activity.detectionLabel(item)

    private fun metric(value: Float?): String = value?.let { "%.3f".format(it) }
        ?: activity.getString(R.string.debug_hud_value_missing)

    private fun leanSourceLabel(source: StudyPostureThresholds.LeanSource): Int = when (source) {
        StudyPostureThresholds.LeanSource.DEFAULT -> R.string.lean_source_default
        StudyPostureThresholds.LeanSource.STUDY_VALUE -> R.string.lean_source_study_value
        StudyPostureThresholds.LeanSource.PITCH_ESTIMATE -> R.string.lean_source_estimate
    }

    private fun postureEventLabel(event: String): String = activity.getString(
        when (event) {
            "headDown" -> R.string.posture_tag_head_down
            "leaningForward" -> R.string.posture_tag_leaning_forward
            "shoulderTilt" -> R.string.posture_tag_shoulder_tilt
            else -> R.string.posture_tag_none
        },
    )

    private fun identityFilterLine(filter: IdentityFilterTelemetry): String {
        if (!filter.enabled) return activity.getString(R.string.debug_hud_identity_off)
        val face = activity.getString(
            if (filter.faceAccepted) R.string.debug_hud_identity_pass
            else R.string.debug_hud_identity_reject,
        )
        val body = activity.getString(
            if (filter.bodyAccepted) R.string.debug_hud_identity_pass
            else R.string.debug_hud_identity_reject,
        )
        val summary = activity.getString(
            R.string.debug_hud_identity_fmt,
            face,
            body,
            filter.ignoredPeople,
            filter.reason,
        )
        val similarities = buildList {
            filter.faceSimilarity?.let { value ->
                add(
                    activity.getString(
                        R.string.debug_hud_identity_similarity_fmt,
                        activity.getString(R.string.debug_hud_identity_face_short),
                        value,
                    ),
                )
            }
            filter.bodySimilarity?.let { value ->
                add(
                    activity.getString(
                        R.string.debug_hud_identity_similarity_fmt,
                        activity.getString(R.string.debug_hud_identity_body_short),
                        value,
                    ),
                )
            }
            add(
                activity.getString(
                    R.string.debug_hud_identity_detail_fmt,
                    activity.getString(R.string.debug_hud_identity_anchor_label),
                    activity.getString(
                        when (filter.anchorStatus) {
                            AnchorStatus.NORMAL -> R.string.debug_hud_identity_anchor_normal
                            AnchorStatus.SHIFTED -> R.string.debug_hud_identity_anchor_shifted
                            AnchorStatus.UNAVAILABLE -> R.string.debug_hud_identity_anchor_unavailable
                        },
                    ),
                ),
            )
        }
        val candidates = buildList {
            if (filter.candidateCount > 0) {
                add(activity.getString(R.string.debug_hud_identity_candidates_fmt, filter.candidateCount))
            }
            filter.runnerUpSimilarity?.let {
                add(activity.getString(R.string.debug_hud_identity_runner_fmt, it))
            }
            filter.margin?.let {
                add(activity.getString(R.string.debug_hud_identity_margin_fmt, it))
            }
        }
        return (listOf(summary) + similarities + candidates).joinToString(" · ")
    }

    private fun movePopup() {
        if (!popup.isShowing) return
        popup.update(x, y, -1, -1, true)
    }

    private fun clampPosition() {
        if (!popup.isShowing) return
        val metrics = activity.resources.displayMetrics
        val maxX = (metrics.widthPixels - card.measuredWidth).coerceAtLeast(0)
        val maxY = (metrics.heightPixels - card.measuredHeight).coerceAtLeast(0)
        x = x.coerceIn(0, maxX)
        y = y.coerceIn(minOf(dp(24), maxY), maxY)
        movePopup()
    }

    private fun sourceLabel(source: String): String = activity.getString(
        when (source) {
            VisionImuArbiter.SOURCE_VISION -> R.string.debug_hud_source_vision
            VisionImuArbiter.SOURCE_IMU -> R.string.debug_hud_source_imu
            else -> R.string.debug_hud_source_none
        },
    )

    private fun cameraLabel(state: CameraState): String = activity.getString(
        when (state) {
            CameraState.IDLE -> R.string.debug_hud_camera_idle
            CameraState.STARTING -> R.string.debug_hud_camera_starting
            CameraState.STREAMING -> R.string.debug_hud_camera_streaming
            CameraState.UNAVAILABLE -> R.string.debug_hud_camera_unavailable
            CameraState.ERROR -> R.string.debug_hud_camera_error
        },
    )

    private fun modeLabel(mode: VisionEngineMode): String = activity.getString(
        when (mode) {
            VisionEngineMode.MEDIAPIPE -> R.string.p07_mode_mediapipe
            VisionEngineMode.MOCK_FALLBACK -> R.string.p07_mode_mock_fallback
            VisionEngineMode.MOCK -> R.string.p07_mode_mock
        },
    )

    private fun booleanLabel(value: Boolean, yesIsValid: Boolean): String = activity.getString(
        when {
            yesIsValid && value -> R.string.debug_hud_yes
            yesIsValid -> R.string.debug_hud_no
            value -> R.string.debug_hud_face_yes
            else -> R.string.debug_hud_face_no
        },
    )

    private fun dp(value: Int): Int = (value * density).toInt()

    private companion object {
        const val COLLAPSED_OBJECT_COUNT = 3
    }
}
