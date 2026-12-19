package com.focusdu.app.ui.pages

import android.view.Gravity
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.focusdu.app.databinding.CalibrationTipCardBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import com.focusdu.app.R
import com.focusdu.app.ai.FocusCoachReasoner
import com.focusdu.app.ai.LiveCoachExplanation
import com.focusdu.app.ai.LiveCoachSignal
import com.focusdu.app.databinding.FragmentPageBinding
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.pomodoro.PomodoroMode
import com.focusdu.app.reminder.ReminderAction
import com.focusdu.app.reminder.ReminderMessageResolver
import com.focusdu.app.reminder.ReminderPersona
import com.focusdu.app.imu.ble.BleImuEngine
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.CameraPreviewBox
import com.focusdu.app.ui.common.FocusDurationDialog
import com.focusdu.app.ui.common.FocusAtmosphereDialog
import com.focusdu.app.ui.common.RingCountdownView
import com.focusdu.app.ui.common.TrendLineChart
import com.focusdu.app.ui.common.resolveUnknownReason
import com.focusdu.app.ui.common.unknownStateLabel
import com.focusdu.app.data.plan.PlanDateUtils
import com.focusdu.app.data.plan.PlanItemType
import com.focusdu.app.focus.FocusAtmosphere
import com.focusdu.app.vision.CameraState
import com.focusdu.app.vision.CameraStatus
import com.focusdu.app.vision.PersonalBaseline
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.VisionEngineMode
import com.focusdu.app.vision.protocol.UnknownReason
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import android.os.Handler
import android.os.Looper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.time.LocalDate

/** P06 番茄钟 —— R1（T3-01 三模式 / T3-02 计时恢复）：环形倒计时 + 提醒边缘横幅 */
class P06PomodoroPage : BasePageFragment() {
    override val ownerTag = "R1 T3-01/T3-02 · 引擎+前台服务已接通"
    override val hintText = "环形倒计时显示剩余进度；持续风险触发提醒时顶部横幅边缘提示（冷却/压制规则在引擎内，验收有单测）。"

    private var pauseResumeBtn: com.google.android.material.button.MaterialButton? = null
    private var customModeButton: com.google.android.material.button.MaterialButton? = null
    private var ring: RingCountdownView? = null
    private var banner: TextView? = null
    private var cameraToggleBtn: com.google.android.material.button.MaterialButton? = null
    private var cameraCardRef: com.google.android.material.card.MaterialCardView? = null
    private var cameraHintRef: TextView? = null
    private var recalibrationNoticeRef: TextView? = null
    private var cameraPreviewBox: CameraPreviewBox? = null
    private var previewView: androidx.camera.view.PreviewView? = null
    private var cameraPreviewShown = false
    private var reminderCountAtStart = 0
    private lateinit var selectedTaskName: TextView
    private lateinit var selectedTaskCaption: TextView
    private lateinit var atmosphereCaption: TextView
    private lateinit var cameraModeCaption: TextView
    private lateinit var focusSessionLabel: TextView
    private val handler = Handler(Looper.getMainLooper())

    override fun onPageReady(view: android.view.View) {
        // 环形倒计时（大数字主视觉）
        ring = RingCountdownView(requireContext()).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 640
            )
        }
        binding.pageBody.addView(ring, 0)

        val taskCard = addCard()
        focusSessionLabel = TextView(requireContext()).apply {
            setText(R.string.p06_focus_session_label)
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
            setPadding(0, 0, 0, dp(5))
        }
        taskCard.addView(focusSessionLabel)
        selectedTaskName = TextView(requireContext()).apply {
            setText(R.string.p06_task_free)
            textSize = 19f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
        }
        selectedTaskCaption = TextView(requireContext()).apply {
            setText(R.string.p06_task_free_caption)
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setPadding(0, dp(4), 0, 0)
        }
        atmosphereCaption = TextView(requireContext()).apply {
            setText(getString(R.string.p06_atmosphere_fmt, getString(R.string.focus_background_bud)))
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
            setPadding(0, dp(5), 0, 0)
        }
        cameraModeCaption = TextView(requireContext()).apply {
            text = getString(
                R.string.focus_camera_placement_fmt,
                getString(vm.activeCameraPlacement.value.labelRes),
            )
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setPadding(0, dp(4), 0, 0)
        }
        taskCard.addView(selectedTaskName)
        taskCard.addView(atmosphereCaption)
        taskCard.addView(cameraModeCaption)
        taskCard.addView(selectedTaskCaption)
        taskCard.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
            setText(R.string.p06_edit_task)
            isAllCaps = false
            setOnClickListener { showTaskPicker() }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        })
        taskCard.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
            setText(R.string.p06_change_background)
            isAllCaps = false
            setOnClickListener {
                FocusAtmosphereDialog.show(
                    requireContext(),
                    vm.focusAtmosphere.value,
                    vm::setFocusAtmosphere,
                )
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        })
        binding.pageBody.removeView(taskCard)
        binding.pageBody.addView(taskCard, 0)

        // 摄像头预览开关（X33）：显示/隐藏互切；分析流与预览并行，开关不影响识别
        val cameraToggle = com.google.android.material.button.MaterialButton(requireContext()).apply {
            text = getString(R.string.p06_camera_show)
            isAllCaps = false
            cornerRadius = resources.getDimensionPixelSize(R.dimen.button_radius)
            backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.focusdu_primary_tint)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        }
        cameraToggleBtn = cameraToggle
        cameraToggle.setOnClickListener { toggleCameraPreview() }
        binding.pageBody.addView(cameraToggle, 1)

        val recalibrationNotice = TextView(requireContext()).apply {
            setText(R.string.camera_move_p06_notice)
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_warning))
            setBackgroundResource(R.drawable.bg_banner_warning)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            isClickable = true
            visibility = android.view.View.GONE
            setOnClickListener { navigateTo(R.id.p03CalibrationPage) }
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        recalibrationNoticeRef = recalibrationNotice
        binding.pageBody.addView(recalibrationNotice, 2)

        val cameraCard = com.google.android.material.card.MaterialCardView(requireContext()).apply {
            radius = resources.getDimensionPixelSize(R.dimen.card_radius).toFloat()
            strokeColor = ContextCompat.getColor(requireContext(), R.color.focusdu_card_stroke)
            strokeWidth = 1
            cardElevation = 0f
            visibility = android.view.View.GONE
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        cameraCardRef = cameraCard
        val previewBox = CameraPreviewBox(requireContext()).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        cameraPreviewBox = previewBox
        previewView = previewBox.previewView
        cameraCard.addView(previewBox)
        val cameraHint = TextView(requireContext()).apply {
            text = getString(R.string.p06_camera_idle_hint)
            textSize = 12f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(10))
        }
        cameraHintRef = cameraHint
        cameraCard.addView(cameraHint)
        binding.pageStatus.visibility = android.view.View.GONE   // P06 状态由环形倒计时承载，空状态卡会留白
        binding.pageBody.addView(cameraCard, 3)

        bindCalibrationTip()

        // 三种模式并排选择（次级样式，等宽）
        val modeRow = addButtonRow()
        addRowButton(modeRow, getString(R.string.p06_mode_standard)) {
            vm.startPomodoro(PomodoroMode.STANDARD)
        }
        addRowButton(modeRow, getString(R.string.p06_mode_deep)) {
            vm.startPomodoro(PomodoroMode.DEEP)
        }
        addRowButton(modeRow, getString(R.string.p06_mode_health)) {
            vm.startPomodoro(PomodoroMode.HEALTH_FIRST)
        }
        customModeButton = addButton(
            getString(R.string.p06_mode_custom, vm.customFocusMinutes.value)
        ) { vm.startPomodoro(PomodoroMode.CUSTOM) }
        addButton(getString(R.string.p06_edit_custom_duration)) {
            FocusDurationDialog.show(
                this,
                vm.customFocusMinutes.value,
                vm::setCustomFocusMinutes,
            )
        }
        pauseResumeBtn = addButton(getString(R.string.p06_pause)) { togglePause() }
        addButton(getString(R.string.p06_give_up)) { vm.giveUp() }
        // X38：专注时最关心实时判读，P06 加直达 P07 的入口（P07 不在底部导航里）
        val insightRow = addButtonRow()
        addRowButton(insightRow, getString(R.string.p06_open_live_status)) {
            navigateTo(R.id.p07VisionMonitorPage)
        }
        addRowButton(insightRow, getString(R.string.p06_open_trend)) {
            navigateTo(R.id.p13HistoryTrendPage)
        }
        val hintCard = addCard(getString(R.string.p06_focus_tip_title))
        hintCard.addView(TextView(requireContext()).apply {
            setText(R.string.p06_focus_tip_body)
            textSize = 13f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        })
        addButton(getString(R.string.p06_feedback)) {
            android.widget.Toast.makeText(
                requireContext(),
                R.string.p06_feedback_coming_soon,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }

        // 提醒边缘横幅（REMIND 决策到达时显示 4 秒；语义色走资源）
        banner = TextView(requireContext()).apply {
            setPadding(24, 20, 24, 20)
            setBackgroundResource(R.drawable.bg_banner_warning)
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_warning))
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = android.view.View.GONE
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = 24 }
        }
        binding.pageBody.addView(banner, 0)
        reminderCountAtStart = vm.reminders.value.size

        viewLifecycleOwner.lifecycleScope.launch {
            vm.customFocusMinutes.collect { minutes ->
                customModeButton?.text = getString(R.string.p06_mode_custom, minutes)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.cameraCalibrationStatus.collect { status ->
                recalibrationNoticeRef?.visibility = if (status.needsRecalibration) {
                    android.view.View.VISIBLE
                } else {
                    android.view.View.GONE
                }
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.selectedPlanTask.collect { task ->
                selectedTaskName.text = task?.title ?: getString(R.string.p06_task_free)
                selectedTaskCaption.text = task?.let {
                    getString(
                        R.string.p06_task_bound_caption,
                        PlanDateUtils.minuteText(it.startMinuteOfDay),
                        it.durationMinutes,
                    )
                } ?: getString(R.string.p06_task_free_caption)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.focusAtmosphere.collect { atmosphere ->
                applyAtmosphere(atmosphere)
                atmosphereCaption.text = getString(
                    R.string.p06_atmosphere_fmt,
                    FocusAtmosphereDialog.label(requireContext(), atmosphere),
                )
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.activeCameraPlacement.collect { placement ->
                cameraModeCaption.text = getString(
                    R.string.focus_camera_placement_fmt,
                    getString(placement.labelRes),
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(vm.debugHudEnabled, vm.visionUi, vm.cameraStatus) { enabled, ui, camera ->
                Triple(enabled, ui, camera)
            }.collect { (enabled, ui, camera) ->
                cameraPreviewBox?.setMirrorHorizontally(camera.isFrontFacing != false)
                cameraPreviewBox?.setObjectDetections(
                    if (enabled && ui is StateStreamDebouncer.UiState.Live) {
                        ui.objects
                    } else {
                        emptyList()
                    },
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.pomodoro.collect { s ->
                if (s.phase != Phase.FOCUS) vm.dismissCalibrationTip()
                focusSessionLabel.text = getString(
                    when (s.phase) {
                        Phase.FOCUS -> R.string.p06_focus_session_active
                        Phase.FOCUS_PAUSED -> R.string.p06_focus_session_paused
                        Phase.BREAK -> R.string.p06_focus_session_break
                        Phase.FINISHED -> R.string.p06_focus_session_finished
                        Phase.IDLE -> R.string.p06_focus_session_label
                    },
                )
                ring?.let { r ->
                    when (s.phase) {
                        Phase.FOCUS -> r.update(
                            s.focusRemainingMs.toFloat() / s.focusTargetMs.coerceAtLeast(1),
                            fmt(s.focusRemainingMs), "专注中 · 第 ${s.roundIndex} 轮", 0xFF2E7D6B.toInt(),
                        )
                        Phase.FOCUS_PAUSED -> r.update(
                            s.focusRemainingMs.toFloat() / s.focusTargetMs.coerceAtLeast(1),
                            fmt(s.focusRemainingMs), "已暂停", 0xFFC65A1E.toInt(),
                        )
                        Phase.BREAK -> r.update(
                            s.breakRemainingMs.toFloat() / s.breakTargetMs.coerceAtLeast(1),
                            fmt(s.breakRemainingMs), "休息中" + if (s.earlyBreakTriggered) "（已提前）" else "", 0xFF3B7EA1.toInt(),
                        )
                        Phase.FINISHED -> r.update(0f, "完成", "本轮结束", 0xFF2E7D6B.toInt())
                        Phase.IDLE -> r.update(1f, "--:--", "选择一种模式开始", 0xFF8A9A94.toInt())
                    }
                }
                pauseResumeBtn?.text = if (s.phase == Phase.FOCUS_PAUSED) "继续" else "暂停"
                cameraHintRef?.text = when (s.phase) {
                    Phase.FOCUS, Phase.BREAK -> ""
                    Phase.FOCUS_PAUSED -> getString(R.string.p06_camera_paused_hint)
                    else -> getString(R.string.p06_camera_idle_hint)
                }
                cameraHintRef?.visibility =
                    if (s.phase == Phase.FOCUS || s.phase == Phase.BREAK) android.view.View.GONE
                    else android.view.View.VISIBLE
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.reminders.collect { list ->
                // 只对本页打开后新出现的提醒弹横幅（历史决策不打扰）
                if (list.size > reminderCountAtStart) {
                    val last = list.lastOrNull() ?: return@collect
                    if (last.action == ReminderAction.REMIND) {
                        banner?.text = vm.reminderText(last.event)
                        banner?.visibility = android.view.View.VISIBLE
                        handler.postDelayed({ banner?.visibility = android.view.View.GONE }, 4000)
                    }
                }
            }
        }
    }

    private fun togglePause() {
        if (vm.pomodoro.value.phase == Phase.FOCUS_PAUSED) vm.resume() else vm.pause()
    }

    private fun showTaskPicker() {
        viewLifecycleOwner.lifecycleScope.launch {
            val today = LocalDate.now()
            val tasks = vm.planEntriesBetween(today, today.plusDays(7))
                .filter { it.type == PlanItemType.FOCUS_TASK && !it.item.completed }
            val labels = mutableListOf(getString(R.string.p06_task_free))
            labels += tasks.map { entry ->
                getString(
                    R.string.p06_task_picker_item,
                    entry.item.dateEpochDay.let { LocalDate.ofEpochDay(it).toString() },
                    PlanDateUtils.minuteText(entry.item.startMinuteOfDay),
                    entry.item.title,
                )
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.p06_choose_task)
                .setItems(labels.toTypedArray()) { _, index ->
                    if (index == 0) {
                        vm.bindPlanTask(null)
                    } else {
                        vm.bindPlanTask(tasks[index - 1].item.id)
                    }
                }
                .setNegativeButton(R.string.common_cancel, null)
                .show()
        }
    }

    private fun applyAtmosphere(atmosphere: FocusAtmosphere) {
        binding.root.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(atmosphere.startColor, atmosphere.endColor),
        ).apply {
            cornerRadius = 0f
        }
    }

    private fun bindCalibrationTip() {
        val card = CalibrationTipCardBinding.inflate(layoutInflater, binding.root, true)
        card.disableTip.setOnClickListener { vm.setCalibrationTipEnabled(false) }
        card.viewAdvice.setOnClickListener {
            if (vm.pauseForCalibrationAdvice()) navigateTo(R.id.p02PositioningPage)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.calibrationTipDeadline.collectLatest {
                    val remaining = vm.calibrationTipRemainingMs()
                    if (remaining > 0) {
                        card.root.visibility = android.view.View.VISIBLE
                        try {
                            delay(remaining)
                        } finally {
                            card.root.visibility = android.view.View.GONE
                        }
                    }
                }
            }
        }
    }

    /** 显示/隐藏摄像头画面；摘除时释放预览绑定，识别分析流不受影响 */
    private fun toggleCameraPreview() {
        cameraPreviewShown = !cameraPreviewShown
        cameraCardRef?.visibility =
            if (cameraPreviewShown) android.view.View.VISIBLE else android.view.View.GONE
        cameraToggleBtn?.text = getString(
            if (cameraPreviewShown) R.string.p06_camera_hide else R.string.p06_camera_show
        )
        if (cameraPreviewShown) {
            previewView?.let { vm.setSessionPreview(it) }
        } else {
            vm.setSessionPreview(null)
        }
    }

    override fun onDestroyView() {
        vm.setSessionPreview(null)   // 页面销毁时摘除预览绑定，避免持有已销毁的视图
        cameraPreviewBox = null
        recalibrationNoticeRef = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun fmt(ms: Long): String {
        val t = ms / 1000
        return "%02d:%02d".format(t / 60, t % 60)
    }
}

/** P07 实时状态小窗 —— R1 接入层（X18，验收：断流 3s 内提示"检测中断"不白屏） */
class P07VisionMonitorPage : BasePageFragment() {
    override val ownerTag: String
        get() = getString(R.string.p07_owner)
    override val hintText: String
        get() = getString(R.string.p07_hint)

    override fun onPageReady(view: android.view.View) {
        val coachCard = addCard(getString(R.string.p07_ai_section))
        val aiSummary = TextView(requireContext()).apply {
            textSize = 16f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink))
            setLineSpacing(dp(4).toFloat(), 1f)
        }
        val aiEvidence = TextView(requireContext()).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        }
        val aiSource = TextView(requireContext()).apply {
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        coachCard.addView(aiSummary)
        coachCard.addView(aiEvidence)
        coachCard.addView(aiSource)
        // X40：明确本页判读是端侧规则引擎，不调用大模型（避免与 P12 的 DeepSeek 混淆）
        coachCard.addView(TextView(requireContext()).apply {
            setText(R.string.p07_ai_local_note)
            textSize = 11f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_text_hint))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) }
        })

        var baseline: PersonalBaseline? = null
        viewLifecycleOwner.lifecycleScope.launch {
            baseline = vm.currentBaseline()
        }
        viewLifecycleOwner.lifecycleScope.launch {
            combine(vm.visionUi, vm.cameraStatus, vm.activeCoachSource) { ui, camera, source ->
                Triple(ui, camera, source)
            }.combine(vm.cameraCalibrationStatus) { state, calibration ->
                P07RenderState(state.first, state.second, state.third, calibration)
            }.collect { state ->
                binding.pageStatus.text = statusText(
                    state.ui,
                    state.camera,
                    vm.visionMode,
                    state.calibration,
                )
                renderAiCoach(
                    aiSummary,
                    aiEvidence,
                    aiSource,
                    state.ui,
                    state.camera,
                    state.source,
                    state.calibration,
                    baseline,
                )
            }
        }

        // X26：IMU 通道状态卡（观测用，不进埋点；连接状态 + 实时判定）
        val imuCard = addCard(getString(R.string.p07_imu_section))
        val imuConn = TextView(requireContext()).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        }
        val imuState = TextView(requireContext()).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        }
        imuCard.addView(imuConn)
        imuCard.addView(imuState)

        viewLifecycleOwner.lifecycleScope.launch {
            vm.imuEngineStatus?.collect { st ->
                val conn = when (st) {
                    is BleImuEngine.Status.Connected -> getString(R.string.p07_imu_conn_connected, st.deviceName)
                    is BleImuEngine.Status.Reconnecting -> getString(R.string.p07_imu_conn_reconnecting)
                    is BleImuEngine.Status.Connecting, is BleImuEngine.Status.Scanning ->
                        getString(R.string.p07_imu_conn_pending)
                    is BleImuEngine.Status.NeedsPermission -> getString(R.string.p07_imu_conn_permission)
                    else -> getString(R.string.p07_imu_conn_off)
                }
                imuConn.text = getString(R.string.p07_imu_conn_fmt, conn) +
                    "　·　" + getString(R.string.p07_imu_mode_fmt, vm.modeLabelForImu())
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.imuUi.collect { u ->
                imuState.text = getString(
                    R.string.p07_imu_state_fmt,
                    when (u) {
                        is StateStreamDebouncer.UiState.Live -> u.stateLabel
                        is StateStreamDebouncer.UiState.Interrupted ->
                            getString(R.string.p07_imu_state_interrupted)
                        StateStreamDebouncer.UiState.Idle -> getString(R.string.p07_imu_state_idle)
                    },
                )
            }
        }
    }

    private fun renderAiCoach(
        summaryView: TextView,
        evidenceView: TextView,
        sourceView: TextView,
        ui: StateStreamDebouncer.UiState,
        camera: CameraStatus,
        source: String,
        calibration: com.focusdu.app.vision.CameraCalibrationStatus,
        baseline: PersonalBaseline?,
    ) {
        evidenceView.visibility = android.view.View.GONE
        sourceView.visibility = android.view.View.GONE
        val unknownReason = resolveUnknownReason(ui, camera, calibration)
        if (unknownReason != null) {
            summaryView.text = unknownStateLabel(requireContext(), unknownReason)
            return
        }
        if (camera.state != CameraState.STREAMING) {
            summaryView.text = when (camera.state) {
                CameraState.STARTING -> getString(R.string.p07_ai_waiting)
                else -> getString(R.string.p07_ai_camera_idle)
            }
            return
        }

        when (ui) {
            StateStreamDebouncer.UiState.Idle -> {
                summaryView.text = getString(R.string.p07_ai_waiting)
            }
            is StateStreamDebouncer.UiState.Interrupted -> {
                summaryView.text = getString(R.string.p07_ai_interrupted)
            }
            is StateStreamDebouncer.UiState.Live -> {
                // X83：身份待确认时不显示「正常专注」，明确提示多人难区分
                if (ui.identityFilter.enabled &&
                    ui.identityFilter.state == com.focusdu.app.vision.identity.PrimaryIdentityStates.PENDING
                ) {
                    summaryView.text = getString(R.string.p07_ai_identity_pending)
                    return
                }
                val explanation = FocusCoachReasoner.explain(
                    state = ui.state,
                    pitchDeg = if (ui.baselineCalibrated) ui.relativeHeadPitchDeg else ui.headPitchDeg,
                    yawDeg = if (ui.baselineCalibrated) ui.relativeHeadYawDeg else ui.headYawDeg,
                    forwardDeg = if (ui.upperBodyForwardValid) ui.upperBodyForwardDeg else 0f,
                    shoulderTiltDeg = if (ui.upperBodyShoulderTiltValid) {
                        kotlin.math.abs(ui.upperBodyShoulderTiltDeg)
                    } else {
                        ui.shoulderTiltDeg
                    },
                    baselinePitchDeg = if (ui.baselineCalibrated) 0f else baseline?.pitchDeg,
                    drowsiness = ui.drowsiness,
                    eyeOpenRatio = ui.eyeOpenRatio,
                    offScreenRatio = ui.offScreenRatio,
                    facePresent = ui.facePresent,
                    source = source,
                    durationMs = ui.updatedAtMs - ui.sinceMs,
                )
                summaryView.text = when (ui.state) {
                    com.focusdu.app.vision.protocol.FusionState.NORMAL -> getString(R.string.p07_ai_normal)
                    com.focusdu.app.vision.protocol.FusionState.NEAR -> getString(R.string.p07_ai_near)
                    com.focusdu.app.vision.protocol.FusionState.HEAD_DOWN -> getString(R.string.p07_ai_head_down)
                    com.focusdu.app.vision.protocol.FusionState.LEANING_FORWARD ->
                        getString(R.string.p07_ai_leaning_forward)
                    com.focusdu.app.vision.protocol.FusionState.SHOULDER_TILT ->
                        getString(R.string.p07_ai_shoulder_tilt)
                    com.focusdu.app.vision.protocol.FusionState.LOOKING_AT_DEVICE ->
                        getString(R.string.p07_ai_looking_device)
                    com.focusdu.app.vision.protocol.FusionState.DISTRACTED_LEFT ->
                        getString(R.string.p07_ai_looking_left)
                    com.focusdu.app.vision.protocol.FusionState.DISTRACTED_RIGHT ->
                        getString(R.string.p07_ai_looking_right)
                    com.focusdu.app.vision.protocol.FusionState.DROWSY -> getString(R.string.p07_ai_drowsy)
                    com.focusdu.app.vision.protocol.FusionState.AWAY -> getString(R.string.p07_ai_away)
                    com.focusdu.app.vision.protocol.FusionState.PASTING -> getString(R.string.p07_ai_pasting)
                    com.focusdu.app.vision.protocol.FusionState.UNKNOWN -> getString(R.string.p07_ai_unknown)
                }
                val evidence = explanation.signals.joinToString("\n") { "• ${signalText(it, ui, baseline)}" }
                val duration = explanation.durationMs / 1000
                evidenceView.text = buildString {
                    appendLine(getString(R.string.p07_ai_evidence_title))
                    append(evidence)
                    if (duration > 0) appendLine().append(getString(R.string.p07_ai_duration, duration))
                }
                evidenceView.visibility = android.view.View.VISIBLE
                sourceView.text = getString(
                    R.string.p07_ai_source_fmt,
                    getString(
                        if (source == FocusCoachReasoner.SOURCE_IMU) {
                            R.string.p07_ai_source_imu
                        } else {
                            R.string.p07_ai_source_vision
                        }
                    ),
                )
                sourceView.visibility = android.view.View.VISIBLE
            }
        }
    }

    private fun signalText(
        signal: LiveCoachSignal,
        ui: StateStreamDebouncer.UiState.Live,
        baseline: PersonalBaseline?,
    ): String = when (signal) {
        LiveCoachSignal.PITCH_ABOVE_BASELINE -> if (ui.baselineCalibrated) {
            getString(R.string.p07_ai_signal_pitch_relative, ui.relativeHeadPitchDeg)
        } else {
            getString(
                R.string.p07_ai_signal_pitch_baseline,
                ui.headPitchDeg,
                baseline?.pitchDeg ?: 0f,
            )
        }
        LiveCoachSignal.HEAD_PITCH_HIGH ->
            getString(
                R.string.p07_ai_signal_pitch_high,
                if (ui.baselineCalibrated) ui.relativeHeadPitchDeg else ui.headPitchDeg,
            )
        LiveCoachSignal.FORWARD_LEAN ->
            getString(R.string.p07_ai_signal_forward, ui.upperBodyForwardDeg)
        LiveCoachSignal.SHOULDER_TILT ->
            getString(R.string.p07_ai_signal_shoulder, ui.shoulderTiltDeg)
        LiveCoachSignal.DISTANCE_NEAR -> getString(R.string.p07_ai_signal_near)
        LiveCoachSignal.EYES_CLOSING ->
            getString(R.string.p07_ai_signal_eyes, ui.eyeOpenRatio)
        LiveCoachSignal.DROWSINESS_LEVEL ->
            getString(R.string.p07_ai_signal_drowsiness, drowsinessLabel(ui.drowsiness))
        LiveCoachSignal.LOOKING_AWAY -> getString(
            R.string.p07_ai_signal_look_away,
            if (ui.baselineCalibrated) ui.relativeHeadYawDeg else ui.headYawDeg,
            ui.offScreenRatio * 100f,
        )
        LiveCoachSignal.LOOKING_LEFT -> getString(R.string.p07_ai_signal_looking_left)
        LiveCoachSignal.LOOKING_RIGHT -> getString(R.string.p07_ai_signal_looking_right)
        LiveCoachSignal.LOOKING_AT_DEVICE -> getString(R.string.p07_ai_signal_looking_device)
        LiveCoachSignal.UNKNOWN_STATE -> getString(R.string.p07_ai_signal_unknown)
        LiveCoachSignal.FACE_NOT_VISIBLE -> getString(R.string.p07_ai_signal_face_missing)
        LiveCoachSignal.PASTING -> getString(R.string.p07_ai_signal_pasting)
        LiveCoachSignal.IMU_FALLBACK -> getString(R.string.p07_ai_signal_imu_fallback)
        LiveCoachSignal.IMU_HEAD_DOWN -> getString(R.string.p07_ai_signal_imu_posture)
        LiveCoachSignal.IMU_AWAY -> getString(R.string.p07_ai_signal_imu_away)
        LiveCoachSignal.IMU_STABLE -> getString(R.string.p07_ai_signal_imu_stable)
        LiveCoachSignal.BASELINE_STABLE -> getString(
            if (baseline == null) R.string.p07_ai_signal_no_baseline else R.string.p07_ai_signal_baseline_stable
        )
        LiveCoachSignal.POSTURE_STATE_PERSISTED -> getString(R.string.p07_ai_signal_posture_persisted)
    }

    private fun drowsinessLabel(value: String): String = getString(
        when (value) {
            "mild" -> R.string.reminder_level_light
            "moderate" -> R.string.reminder_level_moderate
            "severe" -> R.string.reminder_level_severe
            else -> R.string.reminder_level_light
        }
    )

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** 相机没在取流时先说明原因（没开番茄 / 启动中 / 启动失败），避免「等待数据」让人以为是卡死 */
    private fun statusText(
        ui: StateStreamDebouncer.UiState,
        camera: CameraStatus,
        mode: VisionEngineMode,
        calibration: com.focusdu.app.vision.CameraCalibrationStatus,
    ): String {
        val modeText = getString(R.string.p07_runtime_mode, modeLabel(mode))
        val placementText = getString(
            R.string.focus_camera_placement_fmt,
            getString(vm.activeCameraPlacement.value.labelRes),
        )
        val unknownReason = resolveUnknownReason(ui, camera, calibration)
        val calibrationText = if (
            calibration.needsRecalibration && unknownReason != UnknownReason.STALE_CALIBRATION
        ) {
            "\n" + getString(R.string.camera_calibration_status_moved)
        } else {
            ""
        }
        val runtimeInfo = "$modeText\n$placementText$calibrationText"
        if (unknownReason != null) {
            return "${unknownStateLabel(requireContext(), unknownReason)}\n$runtimeInfo"
        }
        if (camera.state != CameraState.STREAMING) {
            val base = when (camera.state) {
                CameraState.STARTING -> getString(R.string.p07_camera_starting)
                CameraState.UNAVAILABLE -> getString(R.string.p07_camera_unavailable)
                CameraState.ERROR -> getString(R.string.p07_camera_error, camera.errorCode ?: "-")
                else -> getString(R.string.p07_camera_idle)
            }
            return "$base\n$runtimeInfo"
        }
        val base = when (ui) {
            is StateStreamDebouncer.UiState.Live -> getString(
                R.string.p07_live, ui.stateLabel, ui.conf, ui.distanceBand, ui.drowsiness,
            )
            is StateStreamDebouncer.UiState.Interrupted -> getString(
                R.string.p07_interrupted, ui.lastState?.label ?: "—",
            )
            StateStreamDebouncer.UiState.Idle -> getString(R.string.p07_camera_waiting)
        }
        return "$base\n$runtimeInfo"
    }

    private fun modeLabel(mode: VisionEngineMode): String = getString(
        when (mode) {
            VisionEngineMode.MEDIAPIPE -> R.string.p07_mode_mediapipe
            VisionEngineMode.MOCK_FALLBACK -> R.string.p07_mode_mock_fallback
            VisionEngineMode.MOCK -> R.string.p07_mode_mock
        }
    )

    private data class P07RenderState(
        val ui: StateStreamDebouncer.UiState,
        val camera: CameraStatus,
        val source: String,
        val calibration: com.focusdu.app.vision.CameraCalibrationStatus,
    )
}

/** P08 提醒中心 —— R1 引擎（T3-03）+ R2 文案（T5-01，验收：36 条文案齐全无医学化表述） */
class P08ReminderCenterPage : BasePageFragment() {
    override val ownerTag = "R1 规则 T3-03 · R2 文案 T5-01"
    override val hintText = "TODO：提醒弹层/边缘提示条样式 + 三套人格文案（温和/教练/简洁严格）。规则链与冷却已在 ReminderEngine 实现，验收有单测。"

    private var silent = false
    private var defer = false

    override fun onPageReady(view: android.view.View) {
        addButton("切换静默模式（全部只记录）") {
            silent = !silent
            vm.setSilent(silent)
            binding.pageStatus.text = if (silent) "静默模式：开" else "静默模式：关"
        }
        addButton("切换延后到休息") {
            defer = !defer
            vm.setDefer(defer)
        }
        addButton("延后距离提醒 60s（演示）") { vm.snooze(com.focusdu.app.reminder.RiskType.DISTANCE) }

        viewLifecycleOwner.lifecycleScope.launch {
            combine(vm.reminders, vm.reminderPersona) { list, persona ->
                list to persona
            }.collect { (list, persona) ->
                if (list.isEmpty()) {
                    binding.pageStatus.text = "尚无提醒决策 —— 开一轮番茄后，Mock 引擎会持续产生风险事件"
                } else {
                    binding.pageStatus.text = list.takeLast(8).reversed().joinToString("\n") { d ->
                        when (d.action) {
                            ReminderAction.REMIND ->
                                "🔔 ${getString(ReminderMessageResolver.resourceId(d.event, persona))}"
                            ReminderAction.LOG_ONLY -> "📝 只记录 ${d.event.type} · ${d.rule}"
                            ReminderAction.DEFER_TO_REST -> "⏩ 延后到休息 ${d.event.type}"
                            ReminderAction.COOLDOWN_SUPPRESSED -> "❄ 冷却压制 ${d.event.type}"
                            ReminderAction.SNOOZE_SUPPRESSED -> "💤 延后压制 ${d.event.type}"
                            ReminderAction.CAP_SUPPRESSED -> "🚫 上限压制 ${d.event.type}"
                            ReminderAction.EDGE_SUPPRESSED -> "↩ 同事件压制 ${d.event.type}"
                            ReminderAction.SILENT_LOGGED -> "🔇 静默记录 ${d.event.type}"
                        }
                    }
                }
            }
        }
    }
}

/** P09 休息页 —— R1（T3-04，验收：休息结束自动写入报告）+ 恢复校验结果展示 */
class P09RestPage : BasePageFragment() {
    override val ownerTag = "R1 休息页 T3-04 · R4 恢复识别 T2-03"
    override val hintText = "休息期间自动统计离开屏幕时长；休息结束时恢复校验结论展示在这里，并自动写入本轮报告（REST_VALIDATED）。"

    override fun onPageReady(view: android.view.View) {
        addButton(getString(R.string.p09_notification_summary_button)) {
            val summaries = vm.notificationSummary()
            binding.pageStatus.text = if (summaries.isEmpty()) {
                getString(R.string.p09_notification_summary_empty)
            } else {
                summaries.joinToString("\n") {
                    getString(R.string.p09_notification_summary_item, it.appLabel, it.count)
                }
            }
        }
        addButton("查看延后消息摘要") {
            val list = vm.drainDeferredForRest()
            binding.pageStatus.text = if (list.isEmpty()) "没有延后的提醒"
            else list.joinToString("\n") { "延后：${it.type}(${it.level}) 持续 ${it.durationMs / 1000}s" }
        }
        addButton("提前结束休息（进入下一轮）") { vm.giveUp() }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.pomodoro.collect { s ->
                when (s.phase) {
                    Phase.BREAK -> {
                        val t = s.breakRemainingMs / 1000
                        val away = vm.currentAwayMs() / 1000
                        binding.pageStatus.text =
                            "休息中 · 剩余 %02d:%02d\n已离开屏幕 $away 秒（≥60 秒算有效休息）\n建议起身远眺".format(t / 60, t % 60)
                    }
                    Phase.FINISHED -> {
                        val check = vm.restCheck()
                        binding.pageStatus.text = check?.summary ?: "本轮结束"
                    }
                    else -> binding.pageStatus.text = "休息页仅在番茄休息阶段生效（当前：${s.phase}）；休息结束后的恢复校验结论也会展示在这里"
                }
            }
        }
    }
}
