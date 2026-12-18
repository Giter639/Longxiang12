package com.focusdu.app

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.focusdu.app.pomodoro.Phase
import com.focusdu.app.ui.common.AppSessionViewModel
import com.focusdu.app.ui.common.PostureDebugHud
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine

/**
 * X02 规定的唯一 Activity：所有页面都是 Fragment，导航见 res/navigation/nav_graph.xml。
 * 附加职责：番茄相位变化时的自动引导（T3-04）——
 *   专注→休息：自动带到 P09 休息页；休息→结束：自动带到 P12 看报告。
 * 仅在相位实际变化时导航一次，用户手动导航不被打断。
 *
 * 返回键语义（产品口径）：P05 首页之外的任何页面按返回 = 回首页（弹回栈到 P05，
 * 不在栈中则兜底直接导航）；已在首页时不再拦截，交给系统默认行为（退出应用）。
 */
class MainActivity : AppCompatActivity() {

    private var lastPhase: Phase? = null
    private var pendingPhaseNavigation: Int? = null
    private lateinit var nav: androidx.navigation.NavController
    private lateinit var postureDebugHud: PostureDebugHud

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val navHost = supportFragmentManager.findFragmentById(R.id.nav_host) as NavHostFragment
        nav = navHost.navController
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.setupWithNavController(nav)
        val bottomNavigation = findViewById<BottomNavigationView>(R.id.bottom_navigation)
        bottomNavigation.setOnItemSelectedListener { item ->
            navigateToTopLevel(item.itemId)
            true
        }
        bottomNavigation.setOnItemReselectedListener { item ->
            navigateToTopLevel(item.itemId)
        }

        // targetSdk 35 在 Android 15+ 强制 edge-to-edge：内容会画进状态栏/导航栏底下。
        // 把系统栏高度作为根布局 padding，全页面（工具栏+内容）统一避让，否则顶部与消息栏重叠。
        val root = findViewById<LinearLayout>(R.id.root_layout)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars()
                    or WindowInsetsCompat.Type.displayCutout()
                    or WindowInsetsCompat.Type.navigationBars()
            )
            v.setPadding(0, bars.top, 0, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }

        // 非首页时接管返回键：弹回栈到首页；首页自身不拦截（可正常退出）
        val backToHome = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (!nav.popBackStack(R.id.p05HomePage, false)) {
                    nav.navigate(R.id.p05HomePage)
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, backToHome)
        nav.addOnDestinationChangedListener { _, destination, _ ->
            backToHome.isEnabled = destination.id != R.id.p05HomePage
            toolbar.visibility = if (destination.id == R.id.p05HomePage) {
                android.view.View.GONE
            } else {
                android.view.View.VISIBLE
            }
            bottomNavigation.visibility = if (destination.id in fullScreenDestinations) {
                android.view.View.GONE
            } else {
                android.view.View.VISIBLE
            }
            destination.id.takeIf { it in topLevelDestinations }?.let { id ->
                bottomNavigation.menu.findItem(id)?.isChecked = true
            }
        }
        findViewById<LinearLayout>(R.id.root_layout).post { handleNavExtra(intent) }   // 通知点击的冷启动跳转（等导航图就绪）

        // 番茄期间的相机绑定到本页面的生命周期（退到后台自动停流，回前台自动恢复）
        val container = (application as FocusDuApp).container
        container.sessionCamera.attachOwner(this)
        val appViewModel = ViewModelProvider(
            this,
            AppSessionViewModel.Factory(application),
        )[AppSessionViewModel::class.java]
        postureDebugHud = PostureDebugHud(this)

        lifecycleScope.launch {
            combine(
                appViewModel.debugHudEnabled,
                appViewModel.visionUi,
                appViewModel.cameraStatus,
                appViewModel.activeCoachSource,
                appViewModel.performance,
            ) { enabled, ui, camera, source, performance ->
                DebugHudRender(enabled, ui, camera, source, performance)
            }.combine(appViewModel.cameraCalibrationStatus) { state, calibration ->
                state.copy(calibration = calibration)
            }.collect { state ->
                if (state.enabled) {
                    postureDebugHud.show()
                    postureDebugHud.render(
                        ui = state.ui,
                        camera = state.camera,
                        source = state.source,
                        performance = state.performance,
                        calibration = state.calibration,
                        mode = appViewModel.visionMode,
                    )
                } else {
                    postureDebugHud.hide()
                }
            }
        }

        lifecycleScope.launch {
            container.pomodoroEngine.state.collect { s ->
                val prev = lastPhase
                lastPhase = s.phase
                if (prev == null || prev == s.phase) return@collect

                when {
                    s.phase == Phase.BREAK && prev == Phase.FOCUS ->
                        navigateForPhase(R.id.p09RestPage)
                    s.phase == Phase.FINISHED && prev == Phase.BREAK ->
                        navigateForPhase(R.id.p12RoundReportPage)
                }
            }
        }
    }

    /** 相位切换导航：退到后台/息屏时先记下，回到 onStart 再执行，避免在不可见状态直接操作导航。 */
    private fun navigateForPhase(destinationId: Int) {
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) ||
            supportFragmentManager.isStateSaved
        ) {
            pendingPhaseNavigation = destinationId
            return
        }
        navigateIfNeeded(destinationId)
    }

    private fun navigateIfNeeded(destinationId: Int) {
        if (nav.currentDestination?.id == destinationId) return
        nav.navigate(destinationId)
    }

    override fun onStart() {
        super.onStart()
        // 休息期间回到前台：停止按“不在前台”累计离屏时长，改由视觉状态判定
        val container = (application as FocusDuApp).container
        container.restValidator.onScreenActive(true)
        pendingPhaseNavigation?.let { dest ->
            pendingPhaseNavigation = null
            navigateIfNeeded(dest)
        }
        // 息屏/后台期间休息结束（进程被回收或 Activity 重建）：恢复后停在休息页时自动带到本轮报告。
        // 这里直接导航：Android 10+ 上 ON_START 在 onStart 返回后才派发，
        // 走 navigateForPhase 会被当成“还没到前台”而永远挂起。
        if (container.pomodoroEngine.state.value.phase == Phase.FINISHED &&
            nav.currentDestination?.id == R.id.p09RestPage
        ) {
            navigateIfNeeded(R.id.p12RoundReportPage)
        }
    }

    override fun onStop() {
        // 休息期间息屏/切后台：相机停流收不到视觉 AWAY，用“不在前台”计为离开屏幕
        (application as FocusDuApp).container.restValidator.onScreenActive(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNavExtra(intent)   // 通知点击的热启动跳转（singleTask 单实例）
    }

    override fun onDestroy() {
        if (::postureDebugHud.isInitialized) postureDebugHud.hide()
        super.onDestroy()
    }

    /** 通知栏点击带出的目标页；只在实际相位对应的页面间跳转，空闲期忽略 */
    private fun handleNavExtra(intent: Intent?) {
        if (!::nav.isInitialized) return
        val dest = when (intent?.getStringExtra(EXTRA_NAV_TARGET)) {
            NAV_TARGET_FOCUS -> R.id.p06PomodoroPage
            NAV_TARGET_BREAK -> R.id.p09RestPage
            NAV_TARGET_REPORT -> R.id.p12RoundReportPage
            NAV_TARGET_REMINDERS -> R.id.p08ReminderCenterPage
            NAV_TARGET_TASK -> R.id.p16PlanPage
            NAV_TARGET_CALIBRATION -> R.id.p03CalibrationPage
            else -> return
        }
        val args = if (dest == R.id.p16PlanPage) {
            Bundle().apply {
                putLong(EXTRA_TASK_ID, intent.getLongExtra(EXTRA_TASK_ID, 0L))
            }
        } else {
            null
        }
        if (dest == R.id.p16PlanPage || nav.currentDestination?.id != dest) {
            nav.navigate(dest, args)
        }
    }

    /**
     * Bottom navigation is intentionally explicit. NavigationUI's generated pop/restore graph
     * can leave the selected tab and destination out of sync; this mapping guarantees that
     * tapping "首页" always lands on P05.
     */
    private fun navigateToTopLevel(destinationId: Int) {
        if (destinationId == R.id.p05HomePage) {
            if (!nav.popBackStack(R.id.p05HomePage, false) &&
                nav.currentDestination?.id != R.id.p05HomePage
            ) {
                val options = NavOptions.Builder()
                    .setPopUpTo(nav.graph.id, true)
                    .setLaunchSingleTop(true)
                    .build()
                nav.navigate(R.id.p05HomePage, null, options)
            }
            return
        }
        if (nav.currentDestination?.id == destinationId) return
        val options = NavOptions.Builder()
            .setPopUpTo(R.id.p05HomePage, false)
            .setLaunchSingleTop(true)
            .build()
        nav.navigate(destinationId, null, options)
    }

    companion object {
        const val EXTRA_NAV_TARGET = "com.focusdu.app.extra.NAV_TARGET"
        const val NAV_TARGET_FOCUS = "focus"
        const val NAV_TARGET_BREAK = "break"
        const val NAV_TARGET_REPORT = "report"
        const val NAV_TARGET_REMINDERS = "reminders"
        const val NAV_TARGET_TASK = "task"
        const val NAV_TARGET_CALIBRATION = "calibration"
        const val EXTRA_TASK_ID = "task_id"
        val topLevelDestinations = setOf(
            R.id.p05HomePage,
            R.id.p16PlanPage,
            R.id.p06PomodoroPage,
            R.id.p13HistoryTrendPage,
            R.id.p11PersonaThemePage,
        )
        val fullScreenDestinations = setOf(
            R.id.p01GuidePage,
            R.id.p02PositioningPage,
            R.id.p03CalibrationPage,
            R.id.p04BaselinePage,
            R.id.p15ImuBindingPage,
        )
    }

    private data class DebugHudRender(
        val enabled: Boolean,
        val ui: com.focusdu.app.vision.StateStreamDebouncer.UiState,
        val camera: com.focusdu.app.vision.CameraStatus,
        val source: String,
        val performance: com.focusdu.app.perf.PerformanceSnapshot,
        val calibration: com.focusdu.app.vision.CameraCalibrationStatus =
            com.focusdu.app.vision.CameraCalibrationStatus(),
    )
}
