package com.focusdu.app.ui.common

import android.app.Application
import android.content.Intent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.focusdu.app.AppContainer
import com.focusdu.app.FocusDuApp
import com.focusdu.app.R
import com.focusdu.app.ai.AiErrorKind
import com.focusdu.app.ai.AiQaTurn
import com.focusdu.app.ai.AiReportInsight
import com.focusdu.app.ai.AiServiceException
import com.focusdu.app.ai.AiSettingsSnapshot
import com.focusdu.app.data.db.ReportEntity
import com.focusdu.app.data.db.PlanItemEntity
import com.focusdu.app.data.plan.PlanEntry
import com.focusdu.app.data.plan.PlanItemDraft
import com.focusdu.app.guard.GuardPermission
import com.focusdu.app.guard.GuardPermissionSnapshot
import com.focusdu.app.guard.LaunchableApp
import com.focusdu.app.imu.ImuEngineMode
import com.focusdu.app.imu.ble.BleImuEngine
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.pomodoro.PomodoroMode
import com.focusdu.app.pomodoro.PomodoroService
import com.focusdu.app.reminder.RiskType
import com.focusdu.app.reminder.ReminderMessageResolver
import com.focusdu.app.reminder.ReminderPersona
import com.focusdu.app.reminder.ReminderScenario
import com.focusdu.app.report.ReportDashboardData
import com.focusdu.app.vision.CalibrationIssue
import com.focusdu.app.vision.CalibrationPromptGate
import com.focusdu.app.vision.CalibrationState
import com.focusdu.app.vision.PersonalBaseline
import com.focusdu.app.vision.TrainingScene
import com.focusdu.app.vision.VisionEngineMode
import com.focusdu.app.vision.protocol.VisionSample
import com.focusdu.app.vision.algo.BaselineCalculator
import com.focusdu.app.vision.algo.CalibrationFrameFeatures
import com.focusdu.app.vision.algo.UpperBodyLeanAnalyzer
import com.focusdu.app.vision.identity.PrimaryIdentityAccumulator
import com.focusdu.app.vision.identity.PrimaryIdentityProfile
import com.focusdu.app.vision.toCalibrationFeatures
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.update
import java.util.Calendar
import java.time.LocalDate

/**
 * X02 统一状态容器：全部页面共用这一个 ViewModel（activityViewModels），
 * 页面不得自行创建引擎或直连数据库 —— 状态只有这一份，报告口径才不会分叉。
 */
class AppSessionViewModel(private val container: AppContainer) : ViewModel() {

    val pomodoro = container.pomodoroEngine.state
    val visionUi = container.debouncer.ui
    val imuUi = container.imuDebouncer.ui   // X22 IMU 状态流（P07 IMU 小窗/调试用，UI 接入在 X23/X24）
    val imuMode: ImuEngineMode = container.imuMode   // X23 引擎模式（P15 绑定页标注，不伪装真数据）
    val imuEngineStatus: StateFlow<BleImuEngine.Status>? =
        (container.imuEngine as? BleImuEngine)?.status
    val activeCoachSource: StateFlow<String> = container.stateArbiter.activeSource
    val reminders = container.reminderEngine.decisions
    val cameraStatus = container.cameraStreamer.status
    val performance = container.performanceMonitor.state
    val visionMode: VisionEngineMode = container.visionMode
    val cameraCalibrationStatus = container.cameraCalibrationState.status
    val debugHudEnabled = container.debugPreferences.postureHudEnabled
    val hybridShadowEnabled = container.debugPreferences.hybridShadowEnabled
    val focusAtmosphere = container.focusAtmospherePreferences.selected
    val calibration = container.calibrationSession.state
    val restrictedPackages = container.guardSettings.restrictedPackages
    val reminderPersona = container.reminderPreferences.persona
    val voiceReminderEnabled = container.reminderPreferences.voiceEnabled
    val trainingScene = container.scenePreferences.scene
    val customFocusMinutes = container.pomodoroPreferences.customFocusMinutes
    val trainingSamples: Flow<VisionSample> = container.visionEngine.samples()

    data class AiCoachUiState(
        val sessionId: Long? = null,
        val insight: AiReportInsight? = null,
        val qaTurns: List<AiQaTurn> = emptyList(),
        val generatingInsight: Boolean = false,
        val answering: Boolean = false,
        val error: AiErrorKind? = null,
    )

    private val _aiCoachUi = MutableStateFlow(AiCoachUiState())
    val aiCoachUi: StateFlow<AiCoachUiState> = _aiCoachUi.asStateFlow()

    private val _selectedPlanTask = MutableStateFlow<PlanItemEntity?>(null)
    val selectedPlanTask: StateFlow<PlanItemEntity?> = _selectedPlanTask.asStateFlow()

    data class PlanSaveOutcome(
        val taskId: Long,
        val offerClearDemoData: Boolean,
    )

    // ---- X54：开始专注前提示固定机位与坐姿校准 ----
    private val calibrationPromptGate = CalibrationPromptGate()

    /** 页面每次「开始专注」前调用：true = 先弹窗询问是否校准 */
    fun shouldPromptCalibrationBeforeStart(): Boolean = calibrationPromptGate.onRequestStart()

    /** 用户在弹窗里选了「去校准」；这次提示之后基线写入成功，下一次开始不再询问 */
    fun onStartCalibrationChosen() = calibrationPromptGate.onChooseCalibrate()

    // ---- 番茄（T3-01/T3-02） ----
    fun startPomodoro(mode: PomodoroMode) = launchPomodoro(mode, _selectedPlanTask.value?.id)

    fun startPomodoroWithTask(mode: PomodoroMode, taskId: Long) = viewModelScope.launch {
        val task = container.planTaskRepository.byId(taskId)?.item
        _selectedPlanTask.value = task
        startPomodoroInternal(mode, task)
    }

    private fun launchPomodoro(mode: PomodoroMode, taskId: Long?) = viewModelScope.launch {
        val task = taskId?.let { container.planTaskRepository.byId(it)?.item }
        startPomodoroInternal(mode, task)
    }

    private suspend fun startPomodoroInternal(mode: PomodoroMode, task: PlanItemEntity?) {
        container.visionEngine.resetSessionIdentityAdaptation()
        container.reminderEngine.resetForNewRound()
        // 进程被杀后 T3-02 会恢复未结束的轮次：用户此时点开始 = 重新开始，
        // 先结束旧轮再启动，否则引擎 start 抛「当前轮次未结束」闪退（模拟器复现实锤）
        if (container.pomodoroEngine.state.value.phase !in
            listOf(Phase.IDLE, Phase.FINISHED)
        ) {
            container.pomodoroEngine.giveUp()
        }
        val todayStart = calendarDayStart()
        val round = container.pomodoroStore.recentSessions(50).count { it.startedAtWall >= todayStart } + 1
        container.pomodoroEngine.start(
            mode = mode,
            roundIndex = round,
            taskId = task?.id,
            taskTitle = task?.title,
        )
        ContextCompat.startForegroundService(
            container.appContext,
            Intent(container.appContext, PomodoroService::class.java),
        )
    }

    fun startCustomPomodoro() = viewModelScope.launch {
        val task = _selectedPlanTask.value
        container.visionEngine.resetSessionIdentityAdaptation()
        container.reminderEngine.resetForNewRound()
        if (container.pomodoroEngine.state.value.phase !in listOf(Phase.IDLE, Phase.FINISHED)) {
            container.pomodoroEngine.giveUp()
        }
        val todayStart = calendarDayStart()
        val round = container.pomodoroStore.recentSessions(50)
            .count { it.startedAtWall >= todayStart } + 1
        container.pomodoroEngine.startCustom(
            roundIndex = round,
            focusMinutes = customFocusMinutes.value,
            taskId = task?.id,
            taskTitle = task?.title,
        )
        ContextCompat.startForegroundService(
            container.appContext,
            Intent(container.appContext, PomodoroService::class.java),
        )
    }

    fun setCustomFocusMinutes(minutes: Int) =
        container.pomodoroPreferences.setCustomFocusMinutes(minutes)

    suspend fun planEntries(date: LocalDate): List<PlanEntry> =
        container.planTaskRepository.entriesForDate(date)

    suspend fun ensurePlanDemoData() {
        container.planTaskRepository.seedDemoDataIfEmpty()
    }

    suspend fun planEntriesBetween(start: LocalDate, endInclusive: LocalDate): List<PlanEntry> =
        container.planTaskRepository.entriesBetween(start, endInclusive)

    suspend fun planEntry(id: Long): PlanEntry? = container.planTaskRepository.byId(id)

    suspend fun nextFocusTask(date: LocalDate = LocalDate.now()): PlanItemEntity? =
        container.planTaskRepository.nextFocusTask(date)

    fun selectPlanTask(taskId: Long?) = viewModelScope.launch {
        _selectedPlanTask.value = taskId?.let { container.planTaskRepository.byId(it)?.item }
    }

    fun bindPlanTask(taskId: Long?) = viewModelScope.launch {
        val task = taskId?.let { container.planTaskRepository.byId(it)?.item }
        _selectedPlanTask.value = task
        if (pomodoro.value.phase in listOf(Phase.FOCUS, Phase.FOCUS_PAUSED, Phase.BREAK)) {
            container.pomodoroEngine.bindTask(task?.id, task?.title)
        }
    }

    suspend fun savePlanItem(draft: PlanItemDraft): PlanSaveOutcome {
        val id = container.planTaskRepository.save(draft)
        val saved = container.planTaskRepository.byId(id)?.item
        if (saved != null && _selectedPlanTask.value?.id == id) {
            _selectedPlanTask.value = saved
            if (pomodoro.value.taskId == id &&
                pomodoro.value.phase in listOf(Phase.FOCUS, Phase.FOCUS_PAUSED, Phase.BREAK)
            ) {
                container.pomodoroEngine.bindTask(saved.id, saved.title)
            }
        }
        val offer = if (draft.id == 0L && !draft.demo && container.planTaskRepository.demoCount() > 0) {
            container.planPreferences.markDemoClearPromptHandled()
        } else {
            false
        }
        return PlanSaveOutcome(id, offer)
    }

    suspend fun deletePlanItem(id: Long): Boolean {
        val active = pomodoro.value
        if (active.taskId == id &&
            active.phase in listOf(Phase.FOCUS, Phase.FOCUS_PAUSED, Phase.BREAK)
        ) {
            return false
        }
        container.planTaskRepository.delete(id)
        if (_selectedPlanTask.value?.id == id) _selectedPlanTask.value = null
        return true
    }

    suspend fun setPlanItemCompleted(id: Long, completed: Boolean) =
        container.planTaskRepository.setCompleted(id, completed)

    suspend fun setPlanSubtaskCompleted(id: Long, completed: Boolean) =
        container.planTaskRepository.setSubtaskCompleted(id, completed)

    suspend fun clearDemoPlanData() = container.planTaskRepository.clearDemoData()

    fun pause() = container.pomodoroEngine.pause()
    fun resume() = container.pomodoroEngine.resume()
    fun giveUp() = viewModelScope.launch { container.pomodoroEngine.giveUp() }

    // ---- 提醒（T3-03） ----
    fun snooze(type: RiskType) = container.reminderEngine.snooze(type)
    fun setSilent(enabled: Boolean) { container.reminderEngine.silentMode = enabled }
    fun setDefer(enabled: Boolean) { container.reminderEngine.deferMode = enabled }
    fun setReminderPersona(persona: ReminderPersona) =
        container.reminderPreferences.setPersona(persona)
    fun setVoiceReminderEnabled(enabled: Boolean) =
        container.reminderPreferences.setVoiceEnabled(enabled)
    fun previewReminderVoice(): Boolean {
        val text = container.appContext.getString(
            ReminderMessageResolver.resourceId(
                ReminderScenario.HEAD_DOWN,
                reminderPersona.value,
            ),
        )
        return container.reminderVoicePlayer.preview(text)
    }

    fun reminderText(event: com.focusdu.app.reminder.RiskEvent): String =
        container.appContext.getString(
            ReminderMessageResolver.resourceId(event, reminderPersona.value)
        )
    fun drainDeferredForRest() = container.reminderEngine.drainDeferredForRest()

    // ---- 番茄页摄像头预览开关（X33） ----
    fun setSessionPreview(view: PreviewView?) = container.sessionCamera.setSessionPreview(view)
    fun beginTrainingCaptureCamera(preview: PreviewView) {
        container.sessionCamera.setSessionPreview(preview)
        container.sessionCamera.setSessionWanted(true)
    }
    fun endTrainingCaptureCamera() {
        container.sessionCamera.setSessionPreview(null)
        container.sessionCamera.setSessionWanted(false)
    }
    fun trainingCameraError(): Throwable? = container.sessionCamera.lastError

    fun beginTrainingIdentityEnrollment() {
        container.visionEngine.setTemporaryPrimaryIdentity(null)
        container.visionEngine.setIdentityEnrollmentEnabled(true)
    }

    fun finishTrainingIdentityEnrollment(profile: PrimaryIdentityProfile) {
        container.visionEngine.setIdentityEnrollmentEnabled(false)
        container.visionEngine.setTemporaryPrimaryIdentity(profile)
    }

    fun cancelTrainingIdentityEnrollment() {
        container.visionEngine.setIdentityEnrollmentEnabled(false)
        container.visionEngine.setTemporaryPrimaryIdentity(null)
    }

    fun setPostureDebugHudEnabled(enabled: Boolean) =
        container.debugPreferences.setPostureHudEnabled(enabled)
    fun setHybridShadowEnabled(enabled: Boolean) =
        container.debugPreferences.setHybridShadowEnabled(enabled)
    suspend fun exportHybridShadowLog(): java.io.File? =
        container.hybridShadowEngine.exportedLog()

    fun setFocusAtmosphere(atmosphere: com.focusdu.app.focus.FocusAtmosphere) =
        container.focusAtmospherePreferences.setSelected(atmosphere)

    // ---- X41 精度样本导出（评测用） ----
    /** @param onExported 返回 (提示文案, 可分享的文件)；文件为 null 表示无样本 */
    fun exportPrecisionSamples(onExported: (String, java.io.File?) -> Unit) = viewModelScope.launch {
        val file = runCatching { container.sampleExporter.exportAll() }.getOrNull()
        val msg = if (file == null) {
            container.appContext.getString(R.string.p11_export_empty)
        } else {
            container.appContext.getString(R.string.p11_export_done, file.name)
        }
        onExported(msg, file)
    }

    // ---- IMU 设备绑定（X23） ----
    fun imuRequiredPermissions(): List<String> =
        (container.imuEngine as? BleImuEngine)?.requiredPermissions() ?: emptyList()

    fun imuRetryConnection() = (container.imuEngine as? BleImuEngine)?.retryConnection()

    fun imuDisconnect() = (container.imuEngine as? BleImuEngine)?.disconnect()

    fun modeLabelForImu(): String = container.appContext.getString(
        when (imuMode) {
            ImuEngineMode.BLE -> R.string.p15_mode_ble
            ImuEngineMode.MOCK_FALLBACK -> R.string.p15_mode_mock_fallback
            ImuEngineMode.MOCK -> R.string.p15_mode_mock
        },
    )

    // ---- 休息恢复校验（T3-04） ----
    fun restCheck() = container.restValidator.lastCheck()
    fun currentAwayMs() = container.restValidator.currentAwayMs()

    // ---- 相机校准（X11 / T1-02 / T1-03）与个人基线（T1-04） ----
    private var calibrationJob: Job? = null
    private var calibrationFrames = mutableListOf<CalibrationFrameFeatures>()
    private var calibrationIdentityAccumulator = PrimaryIdentityAccumulator()

    private val _baselineOutcome = MutableStateFlow<BaselineOutcome>(BaselineOutcome.None)
    val baselineOutcome: StateFlow<BaselineOutcome> = _baselineOutcome.asStateFlow()

    init {
        // 每计入一个有效采集帧，就用该帧时刻的分析样本作为基线特征：基线与校准的帧数口径一致，
        // 校准一旦完成，基线所需的 150 帧就一定齐（相机帧率通常高于算法吞吐，只按分析样本数会不够）。
        container.calibrationSession.onValidFrame = { sample ->
            sample.toCalibrationFeatures()?.let { calibrationFrames.add(it) }
            sample.primaryIdentityObservation?.let { calibrationIdentityAccumulator.add(it) }
        }
        viewModelScope.launch {
            pomodoro.collect { state ->
                val taskId = state.taskId ?: return@collect
                if (state.phase !in listOf(Phase.FOCUS, Phase.FOCUS_PAUSED, Phase.BREAK)) return@collect
                if (_selectedPlanTask.value?.id != taskId) {
                    _selectedPlanTask.value = container.planTaskRepository.byId(taskId)?.item
                }
            }
        }
    }

    fun startCalibration(owner: LifecycleOwner, previewView: PreviewView) {
        calibrationJob?.cancel()
        calibrationFrames = mutableListOf()
        calibrationIdentityAccumulator = PrimaryIdentityAccumulator()
        container.visionEngine.setIdentityEnrollmentEnabled(true)
        container.calibrationSession.start()
        calibrationJob = viewModelScope.launch {
            try {
                container.sessionCamera.startCalibration(owner, previewView, CALIBRATION_TARGET_FPS)
                while (isActive && container.calibrationSession.state.value is CalibrationState.Running) {
                    container.calibrationSession.tick()
                    delay(CALIBRATION_TICK_MS)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled // 离开页面或重新开始：状态由 stopCalibration 复位，不算「相机不可用」
            } catch (_: Exception) {
                container.calibrationSession.fail(CalibrationIssue.CAMERA_UNAVAILABLE)
            }
            finalizeBaseline()
        }
    }

    fun stopCalibration() {
        calibrationJob?.cancel()
        calibrationJob = null
        container.visionEngine.setIdentityEnrollmentEnabled(false)
        container.calibrationSession.cancel()
        container.sessionCamera.endCalibration()   // 番茄仍在进行则自动恢复无预览取流
    }

    /** 校准循环自然结束后调用。保存放在独立协程里：校准一完成就离开页面也不会丢基线 */
    private fun finalizeBaseline() {
        if (container.calibrationSession.state.value !is CalibrationState.Completed) {
            container.visionEngine.setIdentityEnrollmentEnabled(false)
            return
        }
        val frames = calibrationFrames.toList()
        val identityProfile = calibrationIdentityAccumulator.buildProfile()
        container.visionEngine.setIdentityEnrollmentEnabled(false)
        viewModelScope.launch {
            val baseline = BaselineCalculator.compute(
                frames,
                trainingScene.value.storageValue,
                System.currentTimeMillis(),
                identityProfile,
            )
            if (baseline == null) {
                // 正常不会发生（有效帧已满 150）；万一发生要能解释，且不写残缺基线
                _baselineOutcome.value = BaselineOutcome.InsufficientFrames(
                    frames.size, BaselineCalculator.MIN_VALID_FRAMES,
                )
                return@launch
            }
            if (identityProfile == null) {
                _baselineOutcome.value = BaselineOutcome.MissingIdentity
                return@launch
            }
            container.baselineStore.save(baseline)
            container.onBaselineUpdated(baseline)
            calibrationPromptGate.onCalibrated()
            _baselineOutcome.value = BaselineOutcome.Ready(baseline)
        }
    }

    // ---- 专注守护（T4-01/T4-03/T4-05） ----
    fun permissionSnapshot(): Map<GuardPermission, GuardPermissionSnapshot> =
        container.guardPermissions.snapshot()

    fun permissionSettingsIntent(permission: GuardPermission) =
        container.guardPermissions.settingsIntent(permission)

    fun setRestricted(packageName: String, restricted: Boolean) =
        container.guardSettings.setRestricted(packageName, restricted)

    suspend fun loadLaunchableApps(): List<LaunchableApp> = container.launchableApps.load()

    data class NotificationSummaryItem(
        val appLabel: String,
        val count: Int,
    )

    fun notificationSummary(): List<NotificationSummaryItem> {
        val packageManager = container.appContext.packageManager
        return container.notificationMemory.snapshot().map { item ->
            val label = runCatching {
                val info = packageManager.getApplicationInfo(item.packageName, 0)
                packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(item.packageName)
            NotificationSummaryItem(label, item.count)
        }
    }

    fun setTrainingScene(scene: TrainingScene) = container.scenePreferences.setScene(scene)

    fun sceneLabel(storageValue: String): String =
        container.appContext.getString(TrainingScene.fromStorage(storageValue).labelRes)

    // ---- 报告（T6-01/02/03） ----
    suspend fun generateReport(): ReportEntity? {
        val sessionId = container.pomodoroStore.recentSessions(1).firstOrNull()?.sessionId ?: return null
        return container.reportGenerator.generate(sessionId)
    }

    suspend fun latestReport(): ReportEntity? = container.reportGenerator.latest()
    suspend fun recentReports(n: Int): List<ReportEntity> = container.reportGenerator.recent(n)
    suspend fun reportSections(sessionId: Long) = container.reportGenerator.buildSections(sessionId)
    suspend fun reportDashboard(sessionId: Long): ReportDashboardData? =
        container.reportGenerator.dashboard(sessionId)

    // ---- AI focus coach: P07 uses local evidence; P12 uses opt-in DeepSeek calls ----
    fun aiSettingsSnapshot(): AiSettingsSnapshot = container.aiSettings.snapshot()

    fun saveAiConfig(apiKey: String?, model: String, endpoint: String): Boolean =
        runCatching {
            container.aiSettings.saveConfig(apiKey, model, endpoint)
        }.fold(
            onSuccess = {
                _aiCoachUi.update { it.copy(error = null) }
                true
            },
            onFailure = {
                _aiCoachUi.update { it.copy(error = AiErrorKind.BAD_REQUEST) }
                false
            },
        )

    fun clearAiApiKey() {
        container.aiSettings.clearApiKey()
        _aiCoachUi.update { it.copy(error = null) }
    }

    fun openAiReport(sessionId: Long) {
        val current = _aiCoachUi.value
        if (current.sessionId == sessionId) return
        _aiCoachUi.value = AiCoachUiState(
            sessionId = sessionId,
            insight = container.deepSeekFocusCoach.cachedInsight(sessionId),
        )
    }

    fun generateAiInsight(sessionId: Long, force: Boolean = false) {
        val current = _aiCoachUi.value
        if (current.sessionId == sessionId && current.generatingInsight) return
        if (!aiSettingsSnapshot().configured) {
            _aiCoachUi.value = current.copy(
                sessionId = sessionId,
                error = AiErrorKind.NOT_CONFIGURED,
            )
            return
        }
        viewModelScope.launch {
            _aiCoachUi.update {
                it.copy(sessionId = sessionId, generatingInsight = true, error = null)
            }
            try {
                val reportContext = container.reportGenerator.coachContext(sessionId)
                    ?: throw AiServiceException(AiErrorKind.NO_REPORT)
                val insight = container.deepSeekFocusCoach.generateInsight(reportContext, force)
                if (_aiCoachUi.value.sessionId == sessionId) {
                    _aiCoachUi.update {
                        it.copy(insight = insight, generatingInsight = false, error = null)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (_aiCoachUi.value.sessionId == sessionId) {
                    _aiCoachUi.update {
                        it.copy(generatingInsight = false, error = error.toAiErrorKind())
                    }
                }
            }
        }
    }

    fun askAiCoach(sessionId: Long, question: String) {
        val normalized = question.trim()
        val current = _aiCoachUi.value
        if (current.sessionId == sessionId && current.answering) return
        if (normalized.isBlank() || normalized.length > 500) {
            _aiCoachUi.value = current.copy(sessionId = sessionId, error = AiErrorKind.BAD_REQUEST)
            return
        }
        if (!aiSettingsSnapshot().configured) {
            _aiCoachUi.value = current.copy(sessionId = sessionId, error = AiErrorKind.NOT_CONFIGURED)
            return
        }
        viewModelScope.launch {
            _aiCoachUi.update {
                it.copy(sessionId = sessionId, answering = true, error = null)
            }
            try {
                val reportContext = container.reportGenerator.coachContext(sessionId)
                    ?: throw AiServiceException(AiErrorKind.NO_REPORT)
                val answer = container.deepSeekFocusCoach.answer(reportContext, normalized)
                if (_aiCoachUi.value.sessionId == sessionId) {
                    _aiCoachUi.update {
                        it.copy(
                            answering = false,
                            qaTurns = it.qaTurns + AiQaTurn(
                                question = normalized,
                                answer = answer,
                                createdAtWall = System.currentTimeMillis(),
                            ),
                            error = null,
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (_aiCoachUi.value.sessionId == sessionId) {
                    _aiCoachUi.update {
                        it.copy(answering = false, error = error.toAiErrorKind())
                    }
                }
            }
        }
    }

    private fun Throwable.toAiErrorKind(): AiErrorKind =
        (this as? AiServiceException)?.kind ?: AiErrorKind.NETWORK

    /** P05 今日概览：今天的轮数 / 总专注 / 平均风险率 */
    data class TodaySummary(val rounds: Int, val focusMs: Long, val avgRiskRate: Double)

    suspend fun todaySummary(): TodaySummary {
        val today = container.reportGenerator.recent(30).filter { it.generatedAtWall >= calendarDayStart() }
        val risk = today.map { it.riskRate }.filter { it > 0 }
        return TodaySummary(
            rounds = today.size,
            focusMs = today.sumOf { it.focusMs },
            avgRiskRate = if (risk.isNotEmpty()) risk.average() else 0.0,
        )
    }

    // ---- 基线（T1-04） ----
    suspend fun currentBaseline(): PersonalBaseline? = container.baselineStore.current()

    /** 演示用：写入一组固定基线（仅无相机联调）。真机使用请走 P03 校准，真实基线在采集完成时自动生成 */
    suspend fun saveDemoBaseline() {
        val baseline = PersonalBaseline(
            faceScale = 0.30f, pitchDeg = 8f, yawDeg = 3f, forwardDeg = 4f,
            shoulderTiltDeg = 2f, lumFace = 128f, lumBackground = 110f,
            confidence = 0.95f, sampleCount = 160,
            createdAtWall = System.currentTimeMillis(),
            sceneTag = trainingScene.value.storageValue,
            upperBodyLean = UpperBodyLeanAnalyzer.Baseline(
                upX = 0f,
                upY = -1f,
                upZ = 0f,
                sideX = 1f,
                sideY = 0f,
                sideZ = 0f,
                forwardX = 0f,
                forwardY = 0f,
                forwardZ = -1f,
                shoulderWidthMeters = 0.4f,
                shoulderTiltDeg = 0f,
            ),
        )
        container.baselineStore.save(baseline)
        container.onBaselineUpdated(baseline)
        calibrationPromptGate.onCalibrated()
        _baselineOutcome.value = BaselineOutcome.Ready(baseline)
    }

    private fun calendarDayStart(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    class Factory(private val app: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AppSessionViewModel((app as FocusDuApp).container) as T
    }

    private companion object {
        /** 校准取流帧率。150 帧要在 10 秒有效时长内采满：15fps 没有任何余量（相机预热就会超时），30fps 对应 5 秒档 */
        const val CALIBRATION_TARGET_FPS = 30
        const val CALIBRATION_TICK_MS = 250L

    }
}

/** 校准对个人基线的结果，P04 据此展示 */
sealed interface BaselineOutcome {
    data object None : BaselineOutcome
    data object MissingIdentity : BaselineOutcome
    data class Ready(val baseline: PersonalBaseline) : BaselineOutcome
    data class InsufficientFrames(val validFrames: Int, val required: Int) : BaselineOutcome
}
