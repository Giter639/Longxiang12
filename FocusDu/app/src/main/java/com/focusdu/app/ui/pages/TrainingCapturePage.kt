package com.focusdu.app.ui.pages

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.focusdu.app.R
import com.focusdu.app.hybrid.TrainingCapturePlan
import com.focusdu.app.hybrid.TrainingCaptureProgress
import com.focusdu.app.hybrid.TrainingCaptureRow
import com.focusdu.app.hybrid.TrainingCaptureStep
import com.focusdu.app.hybrid.TrainingCsvArchive
import com.focusdu.app.hybrid.TrainingCsvEncoder
import com.focusdu.app.hybrid.TrainingScenario
import com.focusdu.app.hybrid.TrainingVoiceGuide
import com.focusdu.app.vision.identity.PrimaryIdentityAccumulator
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.ui.common.BasePageFragment
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.ceil

/**
 * X59 OPPO 真机训练数据采集页。
 *
 * 每个场景只录一轮约 1 分 51 秒；通过 7 个场景任务覆盖不同机位、高度、场景和光线，
 * 每个场景独立保存 CSV，可分批完成。
 */
class P17TrainingCapturePage : BasePageFragment() {
    override val ownerTag = "R4 X59 · 混合模型训练数据采集"
    override val hintText = "7 个场景任务，每个约 2 分钟；只保存数值特征 CSV，可分批完成并发送到电脑。"

    private lateinit var checklistRoot: LinearLayout
    private lateinit var captureRoot: LinearLayout
    private lateinit var checklistSummary: TextView
    private lateinit var savedCsvSummary: TextView
    private lateinit var sendAllCsvButton: MaterialButton
    private lateinit var manageCsvButton: MaterialButton
    private val statusViews = mutableMapOf<TrainingScenario, TextView>()
    private val actionButtons = mutableMapOf<TrainingScenario, MaterialButton>()

    private lateinit var previewView: PreviewView
    private lateinit var roundText: TextView
    private lateinit var actionText: TextView
    private lateinit var instructionText: TextView
    private lateinit var countdownText: TextView
    private lateinit var frameCountText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var cancelButton: MaterialButton

    private var currentScenario: TrainingScenario? = null
    private var currentRounds: Int = TrainingCapturePlan.DEFAULT_ROUNDS
    private var pendingPermissionForGuide = false
    private var pendingScenario: TrainingScenario? = null
    private var captureJob: Job? = null
    private var sampleJob: Job? = null
    private var capturing = false
    private var captureStartMs = 0L
    private var lastStepKey = ""
    private var exportingAllCsv = false
    private var identityAccumulator = PrimaryIdentityAccumulator()
    private var identityCalibrationFinalized = false
    private var identityReady = false
    private var identityReadyAtMs = Long.MAX_VALUE
    private var tone: ToneGenerator? = null
    private lateinit var voiceGuide: TrainingVoiceGuide
    private val rows = mutableListOf<TrainingCaptureRow>()

    private val progressPreferences by lazy {
        requireContext().getSharedPreferences("training_capture_progress", 0)
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!isAdded) return@registerForActivityResult
        if (!granted) {
            showPermissionBlocked()
            return@registerForActivityResult
        }
        if (pendingPermissionForGuide) {
            pendingPermissionForGuide = false
            showGuideDialog()
        } else {
            val scenario = pendingScenario
            pendingScenario = null
            if (scenario != null) showScenarioPrepDialog(scenario)
        }
    }

    override fun onPageReady(view: View) {
        exportingAllCsv = false
        voiceGuide = TrainingVoiceGuide(requireContext())
        buildChecklist()
        buildCaptureUi()
        renderChecklist()
        when (vm.pomodoro.value.phase) {
            Phase.FOCUS,
            Phase.FOCUS_PAUSED,
            Phase.BREAK,
            -> showCaptureUnavailable()
            else -> {
                if (ContextCompat.checkSelfPermission(
                        requireContext(),
                        Manifest.permission.CAMERA,
                    ) == PackageManager.PERMISSION_GRANTED
                ) {
                    showGuideDialog()
                } else {
                    pendingPermissionForGuide = true
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                }
            }
        }
    }

    private fun buildChecklist() {
        val ctx = requireContext()
        checklistRoot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        binding.pageBody.addView(checklistRoot)
        val summaryCard = addCard(getString(R.string.p17_checklist_title), checklistRoot)
        checklistSummary = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        summaryCard.addView(checklistSummary)

        val savedCard = addCard(getString(R.string.p17_saved_csv_title), checklistRoot)
        savedCsvSummary = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        savedCard.addView(savedCsvSummary)
        sendAllCsvButton = addButtonInto(savedCard, getString(R.string.p17_send_all_csv_disabled)) {
            sendAllSavedCsv()
        }
        manageCsvButton = addButtonInto(savedCard, getString(R.string.p17_send_all_csv_disabled)) {
            showSavedCsvManager()
        }

        TrainingScenario.entries.forEachIndexed { index, scenario ->
            val card = addCard(null, checklistRoot)
            card.addView(TextView(ctx).apply {
                text = getString(R.string.p17_scenario_number_fmt, index + 1, scenarioTitle(scenario))
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            })
            card.addView(TextView(ctx).apply {
                text = scenarioInstruction(scenario)
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
                setLineSpacing(dp(3).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(7) }
            })
            val status = TextView(ctx).apply {
                textSize = 11f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_text_hint))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            statusViews[scenario] = status
            card.addView(status)
            val button = addButtonInto(card, getString(R.string.p17_start_scenario)) {
                requestStartScenario(scenario)
            }
            actionButtons[scenario] = button
        }
    }

    private fun buildCaptureUi() {
        val ctx = requireContext()
        captureRoot = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }
        binding.pageBody.addView(captureRoot)

        val previewCard = addCard(getString(R.string.p17_preview_title), captureRoot)
        previewView = PreviewView(ctx).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(300),
            )
            setBackgroundColor(ContextCompat.getColor(ctx, R.color.focusdu_primary_dark))
        }
        previewCard.addView(previewView)

        val statusCard = addCard(getString(R.string.p17_status_title), captureRoot)
        roundText = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_primary_dark))
        }
        actionText = TextView(ctx).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        instructionText = TextView(ctx).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        countdownText = TextView(ctx).apply {
            textSize = 32f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_primary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        progressBar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
        }
        frameCountText = TextView(ctx).apply {
            text = getString(R.string.p17_frame_count_fmt, 0)
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_text_hint))
        }
        statusCard.addView(roundText)
        statusCard.addView(actionText)
        statusCard.addView(instructionText)
        statusCard.addView(countdownText)
        statusCard.addView(progressBar)
        statusCard.addView(frameCountText)
        cancelButton = addButtonInto(captureRoot, getString(R.string.p17_cancel)) {
            confirmCancelCapture()
        }
        cancelButton.isEnabled = false
    }

    private fun renderChecklist() {
        val completed = TrainingScenario.entries.count { isScenarioDone(it) }
        checklistSummary.text = getString(
            R.string.p17_checklist_summary_fmt,
            completed,
            TrainingScenario.entries.size,
        )
        val csvFiles = savedCsvFiles()
        savedCsvSummary.text = if (csvFiles.isEmpty()) {
            getString(R.string.p17_saved_csv_empty)
        } else {
            getString(R.string.p17_saved_csv_summary_fmt, csvFiles.size)
        }
        sendAllCsvButton.isEnabled = csvFiles.isNotEmpty() && !exportingAllCsv
        sendAllCsvButton.text = if (exportingAllCsv) {
            getString(R.string.p17_saved_csv_packing)
        } else if (csvFiles.isEmpty()) {
            getString(R.string.p17_send_all_csv_disabled)
        } else {
            getString(R.string.p17_send_all_csv_fmt, csvFiles.size)
        }
        manageCsvButton.isEnabled = csvFiles.isNotEmpty() && !exportingAllCsv
        manageCsvButton.text = if (csvFiles.isEmpty()) {
            getString(R.string.p17_send_all_csv_disabled)
        } else {
            getString(R.string.p17_manage_csv_fmt, csvFiles.size)
        }
        TrainingScenario.entries.forEach { scenario ->
            val done = isScenarioDone(scenario)
            statusViews[scenario]?.text = if (done) {
                getString(
                    R.string.p17_scenario_done_fmt,
                    progressPreferences.getInt(prefRoundsKey(scenario), 1),
                    progressPreferences.getString(prefFileKey(scenario), "") ?: "",
                )
            } else {
                getString(R.string.p17_scenario_todo)
            }
            statusViews[scenario]?.setTextColor(
                ContextCompat.getColor(
                    requireContext(),
                    if (done) R.color.focusdu_primary else R.color.focusdu_text_hint,
                ),
            )
            actionButtons[scenario]?.text = getString(
                if (done) R.string.p17_restart_scenario else R.string.p17_start_scenario,
            )
        }
    }

    private fun requestStartScenario(scenario: TrainingScenario) {
        if (vm.pomodoro.value.phase != Phase.IDLE && vm.pomodoro.value.phase != Phase.FINISHED) {
            showCaptureUnavailable()
            return
        }
        if (ContextCompat.checkSelfPermission(
                requireContext(),
                Manifest.permission.CAMERA,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            showScenarioPrepDialog(scenario)
        } else {
            pendingPermissionForGuide = false
            pendingScenario = scenario
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun showScenarioPrepDialog(scenario: TrainingScenario) {
        val ctx = requireContext()
        val savedRounds = progressPreferences.getInt(
            prefRoundsKey(scenario),
            TrainingCapturePlan.DEFAULT_ROUNDS,
        )
        val picker = NumberPicker(ctx).apply {
            minValue = 1
            maxValue = TrainingCapturePlan.MAX_ROUNDS
            value = TrainingCapturePlan.normalizedRounds(savedRounds)
            wrapSelectorWheel = false
        }
        val estimate = TextView(ctx).apply {
            textSize = 13f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_primary_dark))
        }
        fun updateEstimate() {
            val totalSeconds = TrainingCapturePlan.totalDurationMs(picker.value) / 1000
            estimate.text = getString(
                R.string.p17_rounds_estimate_fmt,
                picker.value,
                totalSeconds / 60,
                totalSeconds % 60,
            )
        }
        updateEstimate()
        picker.setOnValueChangedListener { _, _, _ -> updateEstimate() }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            addView(picker)
            addView(estimate, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(10) })
        }
        AlertDialog.Builder(requireContext())
            .setTitle(scenarioTitle(scenario))
            .setMessage(scenarioPrep(scenario))
            .setView(panel)
            .setCancelable(false)
            .setNegativeButton(R.string.p17_back_to_checklist, null)
            .setPositiveButton(R.string.p17_guide_start) { _, _ ->
                startCapture(scenario, picker.value)
            }
            .show()
    }

    private fun showGuideDialog() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_guide_title)
            .setMessage(R.string.p17_guide_body)
            .setCancelable(false)
            .setNegativeButton(R.string.p17_guide_cancel) { _, _ -> popPage() }
            .setPositiveButton(R.string.p17_guide_enter_list) { _, _ -> renderChecklist() }
            .show()
    }

    private fun startCapture(scenario: TrainingScenario, requestedRounds: Int) {
        if (capturing) return
        currentScenario = scenario
        currentRounds = TrainingCapturePlan.normalizedRounds(requestedRounds)
        progressPreferences.edit().putInt(prefRoundsKey(scenario), currentRounds).apply()
        capturing = true
        rows.clear()
        lastStepKey = ""
        identityAccumulator = PrimaryIdentityAccumulator()
        identityCalibrationFinalized = false
        identityReady = false
        identityReadyAtMs = Long.MAX_VALUE
        checklistRoot.visibility = View.GONE
        captureRoot.visibility = View.VISIBLE
        captureRoot.post {
            (captureRoot.parent as? android.view.ViewGroup)
                ?.requestChildFocus(captureRoot, captureRoot)
        }
        cancelButton.isEnabled = true
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        vm.beginTrainingIdentityEnrollment()
        vm.beginTrainingCaptureCamera(previewView)
        captureStartMs = SystemClock.elapsedRealtime() + COUNTDOWN_MS
        voiceGuide.speak(getString(R.string.p17_voice_start))
        roundText.text = getString(R.string.p17_preparing)
        actionText.text = getString(R.string.p17_ready_title)
        instructionText.text = getString(R.string.p17_countdown_hint)
        countdownText.text = "3"
        progressBar.progress = 0
        frameCountText.text = getString(R.string.p17_frame_count_fmt, 0)

        sampleJob = viewLifecycleOwner.lifecycleScope.launch {
            vm.trainingSamples.collect { sample ->
                if (!capturing) return@collect
                val elapsed = sample.tsMs - captureStartMs
                if (elapsed < 0L ||
                    elapsed >= TrainingCapturePlan.totalDurationMs(currentRounds)
                ) {
                    return@collect
                }
                val label = TrainingCapturePlan.labelAt(elapsed, currentRounds) ?: return@collect
                if (elapsed < TrainingCaptureStep.CALIBRATION.durationMs) {
                    sample.primaryIdentityObservation?.let { identityAccumulator.add(it) }
                } else if (!identityReady || sample.tsMs < identityReadyAtMs) {
                    return@collect
                }
                val features = sample.trainingFeatures ?: return@collect
                rows += TrainingCaptureRow(
                    round = (elapsed / TrainingCapturePlan.roundDurationMs).toInt() + 1,
                    tsSec = elapsed / 1000.0,
                    label = label,
                    features = features,
                )
                frameCountText.text = getString(R.string.p17_frame_count_fmt, rows.size)
            }
        }

        captureJob = viewLifecycleOwner.lifecycleScope.launch {
            while (isActive && capturing) {
                val elapsed = SystemClock.elapsedRealtime() - captureStartMs
                if (elapsed < 0L) {
                    countdownText.text = ceil((-elapsed).coerceAtLeast(1L) / 1000.0).toInt().toString()
                } else {
                    val progress = TrainingCapturePlan.progressAt(elapsed, currentRounds)
                    if (progress == null) {
                        finishCapture()
                        break
                    }
                    if (!identityCalibrationFinalized &&
                        elapsed >= TrainingCaptureStep.CALIBRATION.durationMs
                    ) {
                        if (!finalizeTrainingIdentity()) break
                    }
                    renderProgress(progress)
                    if (elapsed > 2_500L && rows.isEmpty() && vm.trainingCameraError() != null) {
                        failCapture(getString(R.string.p17_camera_failed))
                        break
                    }
                }
                delay(100L)
            }
        }
    }

    private fun renderProgress(progress: TrainingCaptureProgress) {
        val scenario = currentScenario ?: return
        val key = "${scenario.id}:${progress.step.name}"
        roundText.text = getString(
            R.string.p17_scenario_stage_fmt,
            scenarioTitle(scenario),
            progress.round,
            currentRounds,
            progress.stepIndex + 1,
            TrainingCaptureStep.entries.size,
        )
        actionText.text = stepTitle(progress.step)
        instructionText.text = stepInstruction(progress.step)
        countdownText.text = getString(
            R.string.p17_seconds_left_fmt,
            ceil(progress.remainingMs / 1000.0).toInt().coerceAtLeast(1),
        )
        progressBar.progress = (
            progress.totalElapsedMs.toDouble() /
                TrainingCapturePlan.totalDurationMs(currentRounds) * 1000
            ).toInt().coerceIn(0, 1000)
        if (key != lastStepKey) {
            lastStepKey = key
            speakStagePrompt(progress)
        }
    }

    private fun finalizeTrainingIdentity(): Boolean {
        identityCalibrationFinalized = true
        if (identityAccumulator.hasMultiplePeopleDetections()) {
            failCapture(getString(R.string.p17_identity_multiple_people))
            return false
        }
        val profile = identityAccumulator.buildProfile()
        if (profile == null) {
            failCapture(getString(R.string.p17_identity_not_ready))
            return false
        }
        vm.finishTrainingIdentityEnrollment(profile)
        identityReady = true
        identityReadyAtMs = SystemClock.elapsedRealtime()
        return true
    }

    private fun finishCapture() {
        if (!capturing) return
        val scenario = currentScenario ?: return
        capturing = false
        captureJob = null
        sampleJob?.cancel()
        sampleJob = null
        stopCamera()
        val snapshot = rows.toList()
        if (snapshot.isEmpty()) {
            failCapture(getString(R.string.p17_no_frames))
            return
        }
        voiceGuide.speak(getString(R.string.p17_voice_finish))
        roundText.text = getString(R.string.p17_saving)
        actionText.text = getString(R.string.p17_finished_title)
        instructionText.text = getString(R.string.p17_finished_hint)
        countdownText.text = getString(R.string.p17_frame_count_fmt, snapshot.size)
        progressBar.progress = 1000
        cancelButton.isEnabled = false
        viewLifecycleOwner.lifecycleScope.launch {
            val file = runCatching { writeCsv(snapshot, scenario, currentRounds) }.getOrNull()
            if (file == null) {
                failCapture(getString(R.string.p17_save_failed))
                return@launch
            }
            markScenarioDone(scenario, file, currentRounds)
            showCompletionDialog(file, snapshot.size, scenario, currentRounds)
        }
    }

    private suspend fun writeCsv(
        data: List<TrainingCaptureRow>,
        scenario: TrainingScenario,
        rounds: Int,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(requireContext().filesDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val model = Build.MODEL.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "device" }
        val file = File(dir, "training_${scenario.id}_r${rounds}_${model}_${stamp}.csv")
        file.writeText(TrainingCsvEncoder.encode(data), Charsets.UTF_8)
        file
    }

    private fun showCompletionDialog(
        file: File,
        frameCount: Int,
        scenario: TrainingScenario,
        rounds: Int,
    ) {
        if (!isAdded) return
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_complete_title)
            .setMessage(getString(
                R.string.p17_complete_body,
                scenarioTitle(scenario),
                rounds,
                frameCount,
                file.name,
            ))
            .setCancelable(false)
            .setPositiveButton(R.string.p17_send_to_pc) { _, _ ->
                shareCsv(file)
                showChecklist()
            }
            .setNeutralButton(R.string.p17_delete_capture_data) { _, _ ->
                confirmDeleteCsv(file) { showChecklist() }
            }
            .setNegativeButton(R.string.p17_back_to_checklist) { _, _ -> showChecklist() }
            .show()
    }

    private fun showChecklist() {
        capturing = false
        captureJob?.cancel()
        captureJob = null
        sampleJob?.cancel()
        sampleJob = null
        vm.cancelTrainingIdentityEnrollment()
        stopCamera()
        voiceGuide.stop()
        captureRoot.visibility = View.GONE
        checklistRoot.visibility = View.VISIBLE
        cancelButton.isEnabled = false
        currentScenario = null
        renderChecklist()
    }

    private fun failCapture(message: String) {
        capturing = false
        captureJob?.cancel()
        captureJob = null
        sampleJob?.cancel()
        sampleJob = null
        vm.cancelTrainingIdentityEnrollment()
        stopCamera()
        voiceGuide.stop()
        cancelButton.isEnabled = false
        roundText.text = getString(R.string.p17_failed)
        actionText.text = getString(R.string.p17_failed_title)
        instructionText.text = message
        countdownText.text = ""
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_failed_title)
            .setMessage(message)
            .setPositiveButton(R.string.p17_back_to_checklist) { _, _ -> showChecklist() }
            .show()
    }

    private fun confirmCancelCapture() {
        if (!capturing) {
            showChecklist()
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_cancel_confirm_title)
            .setMessage(R.string.p17_cancel_confirm_body)
            .setNegativeButton(R.string.p17_continue, null)
            .setPositiveButton(R.string.p17_end_capture) { _, _ -> showChecklist() }
            .show()
    }

    private fun stopCamera() {
        vm.endTrainingCaptureCamera()
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun shareCsv(file: File) {
        runCatching {
            val uri = FileProvider.getUriForFile(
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
            startActivity(Intent.createChooser(intent, getString(R.string.p17_share_title)))
        }.onFailure {
            android.widget.Toast.makeText(
                requireContext(),
                R.string.p17_share_failed,
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun savedCsvExportDir(): File = File(requireContext().filesDir, "exports")

    private fun savedCsvFiles(): List<File> =
        TrainingCsvArchive.findCsvFiles(savedCsvExportDir())

    private fun showSavedCsvManager() {
        if (exportingAllCsv) return
        val files = savedCsvFiles()
        if (files.isEmpty()) {
            Toast.makeText(requireContext(), R.string.p17_saved_csv_none, Toast.LENGTH_LONG).show()
            renderChecklist()
            return
        }
        val ctx = requireContext()
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        panel.addView(TextView(ctx).apply {
            text = getString(R.string.p17_manage_csv_hint)
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
        })
        val rows = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }
        val listHeight = minOf(files.size, 5) * dp(94)
        val scroll = ScrollView(ctx).apply {
            isFillViewport = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                listHeight,
            )
            addView(rows)
        }
        panel.addView(scroll)
        val dialog = AlertDialog.Builder(ctx)
            .setTitle(R.string.p17_manage_csv_title)
            .setView(panel)
            .setNegativeButton(R.string.p17_back, null)
            .create()
        val ripple = TypedValue().also {
            ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
        }.resourceId
        files.forEachIndexed { index, file ->
            if (index > 0) {
                rows.addView(View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(1),
                    )
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.focusdu_card_stroke))
                })
            }
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setBackgroundResource(ripple)
                setPadding(dp(4), dp(10), dp(4), dp(10))
                contentDescription = formatCsvListItem(file)
                setOnClickListener {
                    dialog.dismiss()
                    confirmDeleteCsv(file) { renderChecklist() }
                }
            }
            val scenario = TrainingCsvArchive.scenarioOf(file)
            val title = scenario?.let { scenarioTitle(it) }
                ?: getString(R.string.p17_csv_unknown_scenario)
            val rounds = TrainingCsvArchive.roundsOf(file)
                ?.let { getString(R.string.p17_csv_rounds_fmt, it) }
                ?: getString(R.string.p17_csv_rounds_unknown)
            row.addView(TextView(ctx).apply {
                text = getString(R.string.p17_csv_title_rounds_fmt, title, rounds)
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink))
            })
            row.addView(TextView(ctx).apply {
                text = TrainingCsvArchive.timestampLabelOf(file)
                    ?: getString(R.string.p17_csv_time_unknown)
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_ink_secondary))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(3) }
            })
            row.addView(TextView(ctx).apply {
                text = file.name
                textSize = 11f
                setTextColor(ContextCompat.getColor(ctx, R.color.focusdu_text_hint))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(3) }
            })
            rows.addView(row)
        }
        dialog.show()
    }

    private fun formatCsvListItem(file: File): String {
        val scenario = TrainingCsvArchive.scenarioOf(file)
        val title = scenario?.let { scenarioTitle(it) }
            ?: getString(R.string.p17_csv_unknown_scenario)
        val rounds = TrainingCsvArchive.roundsOf(file)
            ?.let { getString(R.string.p17_csv_rounds_fmt, it) }
            ?: getString(R.string.p17_csv_rounds_unknown)
        val timestamp = TrainingCsvArchive.timestampLabelOf(file)
            ?: getString(R.string.p17_csv_time_unknown)
        return getString(R.string.p17_csv_item_fmt, title, rounds, timestamp, file.name)
    }

    private fun confirmDeleteCsv(file: File, after: () -> Unit) {
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setTitle(R.string.p17_delete_csv_title)
            .setMessage(getString(R.string.p17_delete_csv_body, file.name))
            .setCancelable(false)
            .setNegativeButton(R.string.p17_cancel_action) { _, _ -> after() }
            .setPositiveButton(R.string.p17_delete_csv_confirm) { _, _ ->
                val deleted = TrainingCsvArchive.deleteCsvFile(savedCsvExportDir(), file)
                if (deleted) {
                    TrainingCsvArchive.clearBundles(File(ctx.cacheDir, "training_exports"))
                    syncScenarioProgressFromFiles(savedCsvFiles())
                    Toast.makeText(ctx, R.string.p17_delete_csv_done, Toast.LENGTH_LONG).show()
                } else {
                    Toast.makeText(ctx, R.string.p17_delete_csv_failed, Toast.LENGTH_LONG).show()
                }
                after()
            }
            .show()
    }

    private fun syncScenarioProgressFromFiles(files: List<File>) {
        val editor = progressPreferences.edit()
        val latestByScenario = TrainingCsvArchive.latestByScenario(files)
        TrainingScenario.entries.forEach { scenario ->
            val latest = latestByScenario[scenario]
            if (latest == null) {
                editor.remove(prefDoneKey(scenario))
                    .remove(prefFileKey(scenario))
                    .remove(prefRoundsKey(scenario))
            } else {
                val rounds = TrainingCsvArchive.roundsOf(latest)
                    ?: progressPreferences.getInt(
                        prefRoundsKey(scenario),
                        TrainingCapturePlan.DEFAULT_ROUNDS,
                    )
                editor.putBoolean(prefDoneKey(scenario), true)
                    .putString(prefFileKey(scenario), latest.name)
                    .putInt(prefRoundsKey(scenario), rounds)
            }
        }
        editor.apply()
    }

    private fun sendAllSavedCsv() {
        if (exportingAllCsv) return
        val files = savedCsvFiles()
        if (files.isEmpty()) {
            Toast.makeText(
                requireContext(),
                R.string.p17_saved_csv_none,
                Toast.LENGTH_LONG,
            ).show()
            renderChecklist()
            return
        }
        if (files.size == 1) {
            shareCsv(files.first())
            return
        }

        exportingAllCsv = true
        renderChecklist()
        val cacheDir = File(requireContext().cacheDir, "training_exports")
        viewLifecycleOwner.lifecycleScope.launch {
            val archive = try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                        val output = File(cacheDir, "FocusDu_training_csv_${stamp}.zip")
                        TrainingCsvArchive.zipCsvFiles(files, output)
                    }.getOrNull()
                }
            } finally {
                exportingAllCsv = false
            }
            if (!isAdded) return@launch
            renderChecklist()
            if (archive == null) {
                Toast.makeText(
                    requireContext(),
                    R.string.p17_saved_csv_pack_failed,
                    Toast.LENGTH_LONG,
                ).show()
                return@launch
            }
            shareCsvArchive(archive, files.size)
        }
    }

    private fun shareCsvArchive(file: File, count: Int) {
        runCatching {
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${requireContext().packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.p17_saved_csv_subject_fmt, count))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(
                Intent.createChooser(
                    intent,
                    getString(R.string.p17_saved_csv_share_title_fmt, count),
                ),
            )
        }.onFailure {
            Toast.makeText(
                requireContext(),
                R.string.p17_share_failed,
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun beep() {
        runCatching {
            val generator = tone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55).also {
                tone = it
            }
            generator.startTone(ToneGenerator.TONE_PROP_BEEP, 140)
        }
    }

    private fun speakStagePrompt(progress: TrainingCaptureProgress) {
        val text = if (
            progress.step == TrainingCaptureStep.CALIBRATION &&
            progress.round > 1
        ) {
            getString(R.string.p17_voice_round_start_fmt, progress.round)
        } else {
            getString(
                when (progress.step) {
                    TrainingCaptureStep.CALIBRATION -> R.string.p17_voice_calibration
                    TrainingCaptureStep.NORMAL -> R.string.p17_voice_normal
                    TrainingCaptureStep.HEAD_DOWN -> R.string.p17_voice_head_down
                    TrainingCaptureStep.DISTRACTED_LEFT -> R.string.p17_voice_left
                    TrainingCaptureStep.DISTRACTED_RIGHT -> R.string.p17_voice_right
                    TrainingCaptureStep.DROWSY -> R.string.p17_voice_drowsy
                    TrainingCaptureStep.AWAY -> R.string.p17_voice_away
                    TrainingCaptureStep.RETURN -> R.string.p17_voice_return
                },
            )
        }
        if (!voiceGuide.speak(text)) {
            beep()
        }
    }

    private fun scenarioTitle(scenario: TrainingScenario): String = getString(
        when (scenario) {
            TrainingScenario.FRONT -> R.string.p17_scenario_front_title
            TrainingScenario.LEFT_30 -> R.string.p17_scenario_left_title
            TrainingScenario.RIGHT_30 -> R.string.p17_scenario_right_title
            TrainingScenario.LOW_POSITION -> R.string.p17_scenario_low_title
            TrainingScenario.HIGH_POSITION -> R.string.p17_scenario_high_title
            TrainingScenario.BACKLIGHT_OR_LOW_LIGHT -> R.string.p17_scenario_light_title
            TrainingScenario.DIFFERENT_SCENE -> R.string.p17_scenario_scene_title
        },
    )

    private fun scenarioInstruction(scenario: TrainingScenario): String = getString(
        when (scenario) {
            TrainingScenario.FRONT -> R.string.p17_scenario_front_instruction
            TrainingScenario.LEFT_30 -> R.string.p17_scenario_left_instruction
            TrainingScenario.RIGHT_30 -> R.string.p17_scenario_right_instruction
            TrainingScenario.LOW_POSITION -> R.string.p17_scenario_low_instruction
            TrainingScenario.HIGH_POSITION -> R.string.p17_scenario_high_instruction
            TrainingScenario.BACKLIGHT_OR_LOW_LIGHT -> R.string.p17_scenario_light_instruction
            TrainingScenario.DIFFERENT_SCENE -> R.string.p17_scenario_scene_instruction
        },
    )

    private fun scenarioPrep(scenario: TrainingScenario): String = getString(
        when (scenario) {
            TrainingScenario.FRONT -> R.string.p17_scenario_front_prep
            TrainingScenario.LEFT_30 -> R.string.p17_scenario_left_prep
            TrainingScenario.RIGHT_30 -> R.string.p17_scenario_right_prep
            TrainingScenario.LOW_POSITION -> R.string.p17_scenario_low_prep
            TrainingScenario.HIGH_POSITION -> R.string.p17_scenario_high_prep
            TrainingScenario.BACKLIGHT_OR_LOW_LIGHT -> R.string.p17_scenario_light_prep
            TrainingScenario.DIFFERENT_SCENE -> R.string.p17_scenario_scene_prep
        },
    )

    private fun stepTitle(step: TrainingCaptureStep): String = getString(
        when (step) {
            TrainingCaptureStep.CALIBRATION -> R.string.p17_step_calibration_title
            TrainingCaptureStep.NORMAL -> R.string.p17_step_normal_title
            TrainingCaptureStep.HEAD_DOWN -> R.string.p17_step_head_down_title
            TrainingCaptureStep.DISTRACTED_LEFT -> R.string.p17_step_left_title
            TrainingCaptureStep.DISTRACTED_RIGHT -> R.string.p17_step_right_title
            TrainingCaptureStep.DROWSY -> R.string.p17_step_drowsy_title
            TrainingCaptureStep.AWAY -> R.string.p17_step_away_title
            TrainingCaptureStep.RETURN -> R.string.p17_step_return_title
        },
    )

    private fun stepInstruction(step: TrainingCaptureStep): String = getString(
        when (step) {
            TrainingCaptureStep.CALIBRATION -> R.string.p17_step_calibration_instruction
            TrainingCaptureStep.NORMAL -> R.string.p17_step_normal_instruction
            TrainingCaptureStep.HEAD_DOWN -> R.string.p17_step_head_down_instruction
            TrainingCaptureStep.DISTRACTED_LEFT -> R.string.p17_step_left_instruction
            TrainingCaptureStep.DISTRACTED_RIGHT -> R.string.p17_step_right_instruction
            TrainingCaptureStep.DROWSY -> R.string.p17_step_drowsy_instruction
            TrainingCaptureStep.AWAY -> R.string.p17_step_away_instruction
            TrainingCaptureStep.RETURN -> R.string.p17_step_return_instruction
        },
    )

    private fun isScenarioDone(scenario: TrainingScenario): Boolean =
        progressPreferences.getBoolean(prefDoneKey(scenario), false)

    private fun markScenarioDone(scenario: TrainingScenario, file: File, rounds: Int) {
        progressPreferences.edit()
            .putBoolean(prefDoneKey(scenario), true)
            .putString(prefFileKey(scenario), file.name)
            .putInt(prefRoundsKey(scenario), rounds)
            .apply()
    }

    private fun prefDoneKey(scenario: TrainingScenario) = "done_${scenario.id}"
    private fun prefFileKey(scenario: TrainingScenario) = "file_${scenario.id}"
    private fun prefRoundsKey(scenario: TrainingScenario) = "rounds_${scenario.id}"

    private fun showCaptureUnavailable() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_unavailable_title)
            .setMessage(R.string.p17_unavailable_body)
            .setCancelable(false)
            .setPositiveButton(R.string.p17_back) { _, _ -> popPage() }
            .show()
    }

    private fun showPermissionBlocked() {
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.p17_permission_title)
            .setMessage(R.string.p17_permission_body)
            .setCancelable(false)
            .setPositiveButton(R.string.p17_back) { _, _ -> popPage() }
            .show()
    }

    private fun popPage() {
        runCatching { parentFragmentManager.popBackStack() }
    }

    override fun onDestroyView() {
        capturing = false
        captureJob?.cancel()
        sampleJob?.cancel()
        vm.cancelTrainingIdentityEnrollment()
        vm.endTrainingCaptureCamera()
        requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (::voiceGuide.isInitialized) voiceGuide.release()
        tone?.release()
        tone = null
        super.onDestroyView()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val COUNTDOWN_MS = 3_000L
    }
}
