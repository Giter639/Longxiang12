package com.focusdu.app

import android.content.Context
import android.util.Log
import com.focusdu.app.ai.AiSettings
import com.focusdu.app.ai.DeepSeekClient
import com.focusdu.app.ai.DeepSeekFocusCoach
import com.focusdu.app.core.AndroidMonotonicClock
import com.focusdu.app.core.MonotonicClock
import com.focusdu.app.data.RollingCleaner
import com.focusdu.app.data.db.AppDatabase
import com.focusdu.app.guard.FocusGuardEngine
import com.focusdu.app.guard.GuardPermissions
import com.focusdu.app.guard.GuardSettings
import com.focusdu.app.guard.LaunchableAppRepository
import com.focusdu.app.guard.NotificationMemoryStore
import com.focusdu.app.hybrid.HybridShadowEngine
import com.focusdu.app.imu.ImuEngine
import com.focusdu.app.imu.ImuEngineFactory
import com.focusdu.app.imu.ImuEngineMode
import com.focusdu.app.imu.ImuVisionBridge
import com.focusdu.app.imu.MockImuEngine
import com.focusdu.app.imu.VisionImuArbiter
import com.focusdu.app.imu.ble.BleImuEngine
import com.focusdu.app.perf.DevicePerformanceMonitor
import com.focusdu.app.pomodoro.PomodoroEngine
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.pomodoro.PomodoroPreferences
import com.focusdu.app.pomodoro.PomodoroStore
import com.focusdu.app.pomodoro.RoomPomodoroStore
import com.focusdu.app.reminder.ReminderEngine
import com.focusdu.app.reminder.ReminderPreferences
import com.focusdu.app.reminder.ReminderVoicePlayer
import com.focusdu.app.reminder.RiskEventWire
import com.focusdu.app.report.ReportGenerator
import com.focusdu.app.report.RestValidator
import com.focusdu.app.track.RoomTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

import com.focusdu.app.vision.BaselineStore
import com.focusdu.app.vision.CameraPlacement
import com.focusdu.app.vision.CameraPlacementPreferences
import com.focusdu.app.vision.CameraCalibrationStateStore
import com.focusdu.app.vision.CalibrationSession
import com.focusdu.app.vision.CameraStreamer
import com.focusdu.app.vision.CameraXStreamer
import com.focusdu.app.vision.CameraMoveNotifier
import com.focusdu.app.vision.MockVisionEngine
import com.focusdu.app.vision.MediaPipeVisionEngine
import com.focusdu.app.vision.SessionCameraGate
import com.focusdu.app.vision.StateSpanLogger
import com.focusdu.app.vision.StateStreamDebouncer
import com.focusdu.app.vision.VisionEngine
import com.focusdu.app.vision.VisionEngineFactory
import com.focusdu.app.vision.VisionEngineMode
import com.focusdu.app.vision.CalibrationState
import com.focusdu.app.vision.VisionSampleRecorder
import com.focusdu.app.vision.algo.CameraMoveTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * X02 骨架核心：手工依赖容器（比赛期不引入 Hilt，减少构建变量）。
 * 所有引擎都是进程级单例，UI 通过 AppSessionViewModel 订阅它们的状态流。
 *
 * 已接入：
 * - R3：cameraStreamer = CameraXStreamer（X11）；校准采集与番茄取流共用相机，开关统一走 SessionCameraGate
 * - R4：visionEngine = MediaPipeVisionEngine（X00/T2-10）；基线经 setBaseline 注入（T1-04）
 * - R2：不动代码，只改 res/values/strings.xml 文案（T5-01/T7-01）
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val clock: MonotonicClock = AndroidMonotonicClock()
    val db = AppDatabase.build(appContext)
    val tracker: RoomTracker = RoomTracker(db, appScope)
    val cleaner = RollingCleaner(db, appScope)
    val sampleExporter = com.focusdu.app.data.SampleExporter(appContext, db)   // X41 精度样本导出
    val pomodoroStore: PomodoroStore = RoomPomodoroStore(db)
    val pomodoroPreferences = PomodoroPreferences(appContext)
    val debugPreferences = com.focusdu.app.debug.DebugPreferences(appContext)
    val focusAtmospherePreferences = com.focusdu.app.focus.FocusAtmospherePreferences(appContext)
    val planTaskRepository = com.focusdu.app.data.plan.PlanTaskRepository(
        db,
        com.focusdu.app.plan.TaskReminderScheduler(appContext),
    )
    val planPreferences = com.focusdu.app.data.plan.PlanPreferences(appContext)

    val reminderEngine = ReminderEngine(clock, tracker)
    val reminderPreferences = ReminderPreferences(appContext)
    val reminderVoicePlayer = ReminderVoicePlayer(appContext, reminderPreferences)
    val hybridShadowEngine = HybridShadowEngine(appContext, appScope, debugPreferences)
    val pomodoroEngine = PomodoroEngine(clock, appScope, tracker, pomodoroStore,
        bootCountProvider = {
            android.provider.Settings.Global.getInt(
                appContext.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0,
            )
        })
    val guardPermissions = GuardPermissions(appContext)
    val guardSettings = GuardSettings(appContext)
    val launchableApps = LaunchableAppRepository(appContext)
    val notificationMemory = NotificationMemoryStore(clock)
    val focusGuardEngine = FocusGuardEngine(
        context = appContext,
        scope = appScope,
        clock = clock,
        pomodoroState = pomodoroEngine.state,
        settings = guardSettings,
        permissions = guardPermissions,
        notificationMemory = notificationMemory,
        tracker = tracker,
    )

    val cameraStreamer: CameraStreamer = CameraXStreamer(appContext, clock) // ← R3 接入点
    val calibrationSession = CalibrationSession(clock)
    val cameraPlacementPreferences = CameraPlacementPreferences(appContext)
    val performanceMonitor = DevicePerformanceMonitor(
        context = appContext,
        scope = appScope,
        clock = clock,
        cameraStreamer = cameraStreamer,
    )
    // R4 真引擎优先。arm64 真机使用 MediaPipe；x86_64 模拟器缺少原生 JNI 时自动回退 Mock，
    // P07 会明确显示“模拟器兼容模式（Mock）”，不把演示数据伪装成真实识别。
    private val visionBinding = VisionEngineFactory.bind(
        mediaPipeFactory = {
            MediaPipeVisionEngine(appContext, clock, appScope, cameraStreamer)
        },
        mockFactory = {
            MockVisionEngine(clock, appScope)
        },
        onFallback = { error ->
            Log.e(VISION_TAG, "MediaPipe unavailable; using Mock fallback", error)
        },
    )
    val visionEngine: VisionEngine = visionBinding.engine
    val visionMode: VisionEngineMode = visionBinding.mode
    val sessionCamera = SessionCameraGate(cameraStreamer, appScope)
    val debouncer = StateStreamDebouncer(appScope, clock)
    // X23 IMU 接入点（R4 协议 / R3 设备）：BLE 真引擎优先（BleImuEngine 内部组合 X24 判定层），
    // 本机无蓝牙/初始化失败自动回退 Mock，模式由 imuMode 透出（P15 标注，不伪装真数据）。
    // 独立 debouncer：埋点与提醒是否吃 IMU 流由 X26 融合仲裁统一接线，
    // 避免视觉与 IMU 双源同时写 STATE_SPAN/提醒 造成双计（架构红线：没有第二条数据通路）。
    private val imuBinding = ImuEngineFactory.bind(
        bleFactory = { BleImuEngine(appContext, clock, appScope) },
        mockFactory = { MockImuEngine(clock, appScope) },
        onFallback = { error -> Log.e(IMU_TAG, "BLE unavailable; using Mock fallback", error) },
    )
    val imuEngine: ImuEngine = imuBinding.engine
    val imuMode: ImuEngineMode = imuBinding.mode
    val imuDebouncer = StateStreamDebouncer(appScope, clock)
    // X26 融合仲裁（主备切换）：视觉为主源、断流/遮挡时 IMU 兜底，规则见 VisionImuArbiter；
    // 仲裁后单一状态流喂既有 debouncer 管线，埋点/提醒无双计（下游零改动）
    val stateArbiter = VisionImuArbiter(clock)
    val baselineStore = BaselineStore(db)
    val cameraCalibrationState = CameraCalibrationStateStore(appContext)
    private val _activeCameraPlacement = MutableStateFlow(CameraPlacement.FRONT)
    val activeCameraPlacement: StateFlow<CameraPlacement> = _activeCameraPlacement.asStateFlow()
    private val cameraMoveTracker = CameraMoveTracker()
    private val cameraMoveNotifier = CameraMoveNotifier(
        appContext,
        reminderPreferences,
        reminderVoicePlayer,
    )
    val reportGenerator = ReportGenerator(db, tracker, clock, cleaner)
    val aiSettings = AiSettings(appContext)
    val deepSeekFocusCoach = DeepSeekFocusCoach(appContext, aiSettings, DeepSeekClient())

    private val spanLogger = StateSpanLogger(clock, tracker, pomodoroEngine.state, debouncer.ui)
    private val riskWire = RiskEventWire(
        clock = clock,
        reminderEngine = reminderEngine,
        ui = debouncer.ui,
        focusActive = { pomodoroEngine.state.value.phase == Phase.FOCUS },
        onSevereRisk = { pomodoroEngine.onSevereRisk() },
    )
    private val sampleRecorder = VisionSampleRecorder(db, pomodoroEngine.state)
    val restValidator = RestValidator(clock, tracker)

    fun onAppReady() {
        tracker.sessionBinder = { pomodoroEngine.state.value.sessionId }   // 埋点自动归入当前会话
        cleaner.onAppStart()
        appScope.launch {
            planTaskRepository.seedDemoDataIfEmpty()
            planTaskRepository.scheduleUpcoming()
        }
        focusGuardEngine.start()
        performanceMonitor.bindToStreaming()
        appScope.launch { pomodoroEngine.recoverIfPossible() }          // T3-02 异常恢复
        appScope.launch {
            // 重启后把已保存的个人基线交给引擎，距离判定无需重新校准（T1-04）
            val baseline = baselineStore.current()
            cameraCalibrationState.setBaselineLoaded(
                present = baseline != null,
                identityReady = baseline?.primaryIdentity != null,
                hasStudyPosture = baseline?.studyPosture != null,
            )
            _activeCameraPlacement.value = CameraPlacement.fromStorage(baseline?.sceneTag)
            visionEngine.setBaseline(baseline)
        }
        appScope.launch {
            // 番茄期间自动开关相机：专注、休息阶段开启，其余阶段关闭
            pomodoroEngine.state.map { it.phase }.distinctUntilChanged()
                .collect { sessionCamera.setSessionWanted(SessionCameraGate.sessionNeedsCamera(it)) }
        }
        // X26：双源进仲裁器，仲裁后的单一状态流驱动主防抖 → 埋点/提醒/休息校验照常工作
        appScope.launch {
            visionEngine.samples().collect { sample ->
                stateArbiter.onVisionSample(sample)
            }
        }
        appScope.launch { visionEngine.samples().collect { sampleRecorder.onSample(it) } }   // 采样落盘（只记真实视觉样本）
        appScope.launch { imuEngine.samples().collect { stateArbiter.onImuSample(it) } }
        appScope.launch {
            stateArbiter.arbitrated.collect { sample ->
                debouncer.onSample(sample)
                val focusState = pomodoroEngine.state.value
                hybridShadowEngine.onSample(
                    sample = sample,
                    ruleState = sample.state,
                    sessionId = focusState.sessionId,
                    inFocus = focusState.phase == Phase.FOCUS,
                )
            }
        }
        // X22：IMU 样本 → 六态映射桥 → 独立观测通道（imuUi 调试/后续 P07 IMU 小窗，不进埋点）
        appScope.launch {
            imuEngine.samples().map { ImuVisionBridge.toVisionSample(it) }
                .collect { imuDebouncer.onSample(it) }
        }
        appScope.launch { visionEngine.samples().collect { calibrationSession.onVisionSample(it) } }
        appScope.launch { cameraStreamer.frames().collect { calibrationSession.onFrame(it) } }
        // 采集由页面控制，已采满的这一轮由应用负责提交，不受 P03 销毁影响。
        appScope.launch {
            calibrationSession.state.collect { state ->
                if (state !is CalibrationState.Saving) return@collect
                visionEngine.setIdentityEnrollmentEnabled(false)
                calibrationSession.savePending(
                    cameraPlacementPreferences.placement.value.storageValue,
                    System.currentTimeMillis(),
                    baselineStore::saveCalibration,
                ) { saved ->
                    onBaselineUpdated(saved)
                }
            }
        }
        appScope.launch {
            cameraStreamer.frames().collect { frame ->
                // X55：提醒只认「机位确实变了」，轻点屏幕产生的瞬时晃动不算（校准采集仍用瞬时晃动暂停）
                val moved = cameraMoveTracker.update(
                    tsMs = frame.tsMs,
                    isCameraRelocated = frame.isCameraRelocated,
                    inFocus = pomodoroEngine.state.value.phase == Phase.FOCUS,
                    hasBaseline = cameraCalibrationState.status.value.hasBaseline,
                )
                if (moved && cameraCalibrationState.markMovementDetected()) {
                    calibrationSession.invalidateCompleted()
                    cameraMoveNotifier.notifyMovement()
                }
            }
        }
        spanLogger.start(appScope)
        riskWire.start(appScope)
        // T3-04 休息恢复校验：观察相位变化 + 实时状态流
        appScope.launch {
            pomodoroEngine.state
                .map { it.phase to it.sessionId }
                .distinctUntilChanged()
                .collect { (phase, sid) -> restValidator.onPhase(phase, sid) }
        }
        appScope.launch {
            debouncer.ui.collect { u ->
                (u as? StateStreamDebouncer.UiState.Live)?.let { restValidator.onVisionState(it.state) }
            }
        }
    }

    private fun onBaselineUpdated(baseline: com.focusdu.app.vision.PersonalBaseline) {
        _activeCameraPlacement.value = CameraPlacement.fromStorage(baseline.sceneTag)
        visionEngine.setBaseline(baseline)
        cameraCalibrationState.markCalibrated(baseline.studyPosture != null)
        cameraMoveTracker.reset()
        cameraMoveNotifier.clear()
    }

    private companion object {
        const val VISION_TAG = "FocusDuVision"
        const val IMU_TAG = "FocusDuImu"
    }
}
