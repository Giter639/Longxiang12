package com.focusdu.app.ui.pages

import android.content.Intent
import android.widget.CheckBox
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.guard.GuardPermission
import com.focusdu.app.guard.GuardPermissionState
import com.focusdu.app.guard.LaunchableApp
import com.focusdu.app.reminder.ReminderPersona
import com.focusdu.app.ui.common.AiConfigDialog
import com.focusdu.app.ui.common.BasePageFragment
import com.focusdu.app.ui.common.FocusDurationDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.button.MaterialButton

/**
 * P10–P11：专注守护与个性化。
 */

/** P10 限制应用拦截页（软守护） —— R3（T4-03 触发延迟<300ms / T4-05 紧急放行零误拦） */
class P10GuardInterceptPage : BasePageFragment() {
    override val ownerTag: String
        get() = getString(R.string.p10_owner)
    override val hintText: String
        get() = getString(R.string.p10_hint)

    private val checkboxes = mutableMapOf<String, CheckBox>()
    private var appsLoaded = false
    private var permissionSummary = ""
    private lateinit var appsCard: LinearLayout

    override fun onPageReady(view: android.view.View) {
        appsCard = addCard(getString(R.string.p10_apps_section))
        addButton(getString(R.string.p10_open_overlay_permission)) {
            runCatching {
                startActivity(
                    vm.permissionSettingsIntent(GuardPermission.OVERLAY)
                )
            }
        }
        addButton(getString(R.string.p10_open_usage_permission)) {
            runCatching {
                startActivity(
                    vm.permissionSettingsIntent(GuardPermission.USAGE_ACCESS)
                )
            }
        }
        addButton(getString(R.string.p10_refresh_permissions)) {
            refreshPermissionStatus()
        }
        addButton(getString(R.string.p10_back_home)) { returnToHome() }

        viewLifecycleOwner.lifecycleScope.launch {
            val apps = withContext(Dispatchers.IO) { vm.loadLaunchableApps() }
            renderApps(apps)
            appsLoaded = true
            updateSummary(vm.restrictedPackages.value.size)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            vm.restrictedPackages.collect { selected ->
                checkboxes.forEach { (packageName, checkBox) ->
                    checkBox.setOnCheckedChangeListener(null)
                    checkBox.isChecked = packageName in selected
                    checkBox.setOnCheckedChangeListener { _, checked ->
                        vm.setRestricted(packageName, checked)
                    }
                }
                updateSummary(selected.size)
            }
        }
        refreshPermissionStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStatus()
    }

    private fun renderApps(apps: List<LaunchableApp>) {
        apps.forEach { app ->
            val checkBox = CheckBox(requireContext()).apply {
                text = app.label
                isChecked = app.packageName in vm.restrictedPackages.value
                setOnCheckedChangeListener { _, checked ->
                    vm.setRestricted(app.packageName, checked)
                }
            }
            checkboxes[app.packageName] = checkBox
            appsCard.addView(checkBox)
        }
        if (apps.isEmpty()) {
            binding.pageStatus.text = getString(R.string.p10_no_apps)
        }
    }

    private fun refreshPermissionStatus() {
        if (view == null) return
        val snapshot = vm.permissionSnapshot()
        val usage = snapshot[GuardPermission.USAGE_ACCESS]?.state
        val overlay = snapshot[GuardPermission.OVERLAY]?.state
        val ready = usage == GuardPermissionState.GRANTED &&
            overlay == GuardPermissionState.GRANTED
        permissionSummary = getString(
            R.string.p10_permission_status,
            stateText(usage),
            stateText(overlay),
            getString(if (ready) R.string.p10_ready else R.string.p10_not_ready),
        )
        updateSummary(vm.restrictedPackages.value.size)
    }

    private fun updateSummary(count: Int) {
        binding.pageStatus.text = if (appsLoaded) {
            getString(R.string.p10_permission_and_selection, permissionSummary, count)
        } else {
            permissionSummary
        }
    }

    private fun stateText(state: GuardPermissionState?): String = getString(
        when (state) {
            GuardPermissionState.GRANTED -> R.string.permission_granted
            GuardPermissionState.REVOKED -> R.string.permission_revoked
            else -> R.string.permission_denied
        }
    )
}

/** P11 提醒人格与主题 —— R2 文案（T5-01）；AI 只生成受约束参数、用户预览确认后应用 */
class P11PersonaThemePage : BasePageFragment() {
    override val ownerTag: String
        get() = getString(R.string.p11_owner)
    override val hintText: String
        get() = getString(R.string.p11_hint)

    private val personaButtons = mutableMapOf<ReminderPersona, MaterialButton>()
    private lateinit var customDurationSummary: android.widget.TextView
    private lateinit var aiStatusText: android.widget.TextView
    private lateinit var debugHudButton: MaterialButton
    private lateinit var hybridShadowButton: MaterialButton
    private lateinit var calibrationStatusText: android.widget.TextView
    private lateinit var voiceReminderButton: MaterialButton

    override fun onPageReady(view: android.view.View) {
        addSectionLabel(getString(R.string.p11_section_focus_duration))
        customDurationSummary = android.widget.TextView(requireContext()).apply {
            textSize = 14f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
        }
        binding.pageBody.addView(customDurationSummary)
        addButton(getString(R.string.p11_edit_custom_duration)) {
            FocusDurationDialog.show(
                this,
                vm.customFocusMinutes.value,
                vm::setCustomFocusMinutes,
            )
        }

        addSectionLabel(getString(R.string.p11_section_persona))
        ReminderPersona.entries.forEach { persona ->
            val button = addButton(personaLabel(persona)) {
                vm.setReminderPersona(persona)
            }
            personaButtons[persona] = button
        }

        addSectionLabel(getString(R.string.p11_section_voice))
        binding.pageBody.addView(android.widget.TextView(requireContext()).apply {
            setText(R.string.p11_voice_hint)
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        voiceReminderButton = addButton(getString(R.string.p11_voice_enabled)) {
            vm.setVoiceReminderEnabled(!vm.voiceReminderEnabled.value)
        }
        addButton(getString(R.string.p11_voice_preview)) {
            val ok = vm.previewReminderVoice()
            android.widget.Toast.makeText(
                requireContext(),
                if (ok) R.string.p11_voice_preview_started else R.string.p11_voice_unavailable,
                android.widget.Toast.LENGTH_SHORT,
            ).show()
        }

        addSectionLabel(getString(R.string.p11_section_guard_device))
        calibrationStatusText = android.widget.TextView(requireContext()).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setPadding(0, 0, 0, dp(8))
        }
        binding.pageBody.addView(calibrationStatusText)
        val calibrationSwitch = com.google.android.material.materialswitch.MaterialSwitch(requireContext()).apply {
            setText(R.string.p11_calibration_tip)
            isChecked = vm.calibrationTipEnabled.value
            minimumHeight = dp(48)
            setOnCheckedChangeListener { _, enabled ->
                if (enabled != vm.calibrationTipEnabled.value) vm.setCalibrationTipEnabled(enabled)
            }
        }
        binding.pageBody.addView(calibrationSwitch)
        viewLifecycleOwner.lifecycleScope.launch {
            vm.calibrationTipEnabled.collect { calibrationSwitch.isChecked = it }
        }
        addButton(getString(R.string.p11_open_positioning)) { navigateTo(R.id.p02PositioningPage) }
        addButton(getString(R.string.p11_open_reminders)) { navigateTo(R.id.p08ReminderCenterPage) }
        addButton(getString(R.string.p11_open_guard)) { navigateTo(R.id.p10GuardInterceptPage) }
        addButton(getString(R.string.p11_open_imu)) { navigateTo(R.id.p15ImuBindingPage) }

        // X38：AI 接口配置入口（此前只在 P12 报告页，用户找不到）
        addSectionLabel(getString(R.string.p11_section_ai))
        aiStatusText = android.widget.TextView(requireContext()).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
        }
        binding.pageBody.addView(aiStatusText)
        addButton(getString(R.string.p11_configure_ai)) {
            AiConfigDialog.show(requireContext(), vm.aiSettingsSnapshot()) { key, model, endpoint ->
                vm.saveAiConfig(key, model, endpoint).also { refreshAiStatus() }
            }
        }
        refreshAiStatus()

        // X41：精度评测样本导出（评测前务必导出，报告生成后原始样本会被清理）
        addSectionLabel(getString(R.string.p11_section_precision))
        addButton(getString(R.string.p11_export_samples)) {
            vm.exportPrecisionSamples { msg, file ->
                if (view == null) return@exportPrecisionSamples
                android.widget.Toast.makeText(requireContext(), msg, android.widget.Toast.LENGTH_LONG).show()
                if (file != null) shareCsv(file)
            }
        }

        addSectionLabel(getString(R.string.p11_section_debug))
        addButton(getString(R.string.p11_open_training_capture)) {
            navigateTo(R.id.p17TrainingCapturePage)
        }
        binding.pageBody.addView(android.widget.TextView(requireContext()).apply {
            setText(R.string.p11_debug_hud_hint)
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        debugHudButton = addButton(getString(R.string.p11_debug_hud_off)) {
            vm.setPostureDebugHudEnabled(!vm.debugHudEnabled.value)
        }
        binding.pageBody.addView(android.widget.TextView(requireContext()).apply {
            setText(R.string.p11_hybrid_shadow_hint)
            textSize = 13f
            setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        hybridShadowButton = addButton(getString(R.string.p11_hybrid_shadow_off)) {
            vm.setHybridShadowEnabled(!vm.hybridShadowEnabled.value)
        }
        addButton(getString(R.string.p11_hybrid_shadow_export)) {
            viewLifecycleOwner.lifecycleScope.launch {
                val file = vm.exportHybridShadowLog()
                android.widget.Toast.makeText(
                    requireContext(),
                    getString(
                        if (file == null) R.string.p11_hybrid_shadow_export_empty
                        else R.string.p11_hybrid_shadow_export_done,
                    ),
                    android.widget.Toast.LENGTH_LONG,
                ).show()
                if (file != null) shareCsv(file)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.customFocusMinutes.collect { minutes ->
                customDurationSummary.text =
                    getString(R.string.p11_custom_duration_summary, minutes)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.reminderPersona.collect { selected ->
                personaButtons.forEach { (persona, button) ->
                    if (persona == selected) {
                        button.backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.focusdu_primary)
                        button.setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_on_primary))
                    } else {
                        button.backgroundTintList = ContextCompat.getColorStateList(requireContext(), R.color.focusdu_primary_tint)
                        button.setTextColor(ContextCompat.getColor(requireContext(), R.color.focusdu_primary_dark))
                    }
                }
                binding.pageStatus.text = getString(
                    R.string.persona_selected_summary,
                    personaLabel(selected),
                    personaDescription(selected),
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.voiceReminderEnabled.collect { enabled ->
                voiceReminderButton.text = getString(
                    if (enabled) R.string.p11_voice_enabled else R.string.p11_voice_disabled,
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.debugHudEnabled.collect { enabled ->
                debugHudButton.text = getString(
                    if (enabled) R.string.p11_debug_hud_on else R.string.p11_debug_hud_off,
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.hybridShadowEnabled.collect { enabled ->
                hybridShadowButton.text = getString(
                    if (enabled) R.string.p11_hybrid_shadow_on else R.string.p11_hybrid_shadow_off,
                )
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            vm.cameraCalibrationStatus.collect { status ->
                when {
                    status.needsIdentityEnrollment -> {
                        calibrationStatusText.setText(R.string.camera_calibration_status_identity_required)
                        calibrationStatusText.setTextColor(
                            ContextCompat.getColor(requireContext(), R.color.focusdu_warning),
                        )
                    }

                    status.needsRecalibration -> {
                        calibrationStatusText.setText(R.string.camera_calibration_status_moved)
                        calibrationStatusText.setTextColor(
                            ContextCompat.getColor(requireContext(), R.color.focusdu_warning),
                        )
                    }

                    // X82：旧基线没录读写姿势，只提示不拦截
                    status.hasBaseline && !status.hasStudyPosture -> {
                        calibrationStatusText.setText(R.string.camera_calibration_status_study_missing)
                        calibrationStatusText.setTextColor(
                            ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary),
                        )
                    }

                    status.hasBaseline -> {
                        calibrationStatusText.setText(R.string.camera_calibration_status_ready)
                        calibrationStatusText.setTextColor(
                            ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary),
                        )
                    }

                    else -> {
                        calibrationStatusText.setText(R.string.camera_calibration_status_unconfigured)
                        calibrationStatusText.setTextColor(
                            ContextCompat.getColor(requireContext(), R.color.focusdu_ink_secondary),
                        )
                    }
                }
            }
        }
    }

    /** X41：用系统分享把 CSV 发出去（微信/邮件/网盘皆可），免去 adb 取文件 */
    private fun shareCsv(file: java.io.File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, getString(R.string.p11_export_share)))
        }.onFailure {
            android.widget.Toast.makeText(
                requireContext(), R.string.p11_export_share_failed, android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun refreshAiStatus() {
        if (!::aiStatusText.isInitialized) return
        val s = vm.aiSettingsSnapshot()
        aiStatusText.text = if (s.configured) {
            getString(R.string.p12_ai_configured, s.model)
        } else {
            getString(R.string.p12_ai_not_configured)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun personaLabel(persona: ReminderPersona): String = getString(
        when (persona) {
            ReminderPersona.GENTLE -> R.string.persona_gentle
            ReminderPersona.COACH -> R.string.persona_coach
            ReminderPersona.STRICT -> R.string.persona_strict
        }
    )

    private fun personaDescription(persona: ReminderPersona): String = getString(
        when (persona) {
            ReminderPersona.GENTLE -> R.string.persona_gentle_description
            ReminderPersona.COACH -> R.string.persona_coach_description
            ReminderPersona.STRICT -> R.string.persona_strict_description
        }
    )
}
