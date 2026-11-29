package com.focusdu.app

import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.setupWithNavController
import com.focusdu.app.pomodoro.Phase
import com.google.android.material.appbar.MaterialToolbar
import kotlinx.coroutines.launch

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
    private lateinit var nav: androidx.navigation.NavController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val navHost = supportFragmentManager.findFragmentById(R.id.nav_host) as NavHostFragment
        nav = navHost.navController
        findViewById<MaterialToolbar>(R.id.toolbar).setupWithNavController(nav)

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
        }
        findViewById<LinearLayout>(R.id.root_layout).post { handleNavExtra(intent) }   // 通知点击的冷启动跳转（等导航图就绪）

        // 番茄期间的相机绑定到本页面的生命周期（退到后台自动停流，回前台自动恢复）
        val container = (application as FocusDuApp).container
        container.sessionCamera.attachOwner(this)

        lifecycleScope.launch {
            container.pomodoroEngine.state.collect { s ->
                val prev = lastPhase
                lastPhase = s.phase
                if (prev == null || prev == s.phase) return@collect

                when {
                    s.phase == Phase.BREAK && prev == Phase.FOCUS ->
                        nav.navigate(R.id.p09RestPage)
                    s.phase == Phase.FINISHED && prev == Phase.BREAK ->
                        if (nav.currentDestination?.id != R.id.p12RoundReportPage) {
                            nav.navigate(R.id.p12RoundReportPage)
                        }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleNavExtra(intent)   // 通知点击的热启动跳转（singleTask 单实例）
    }

    /** 通知栏点击带出的目标页；只在实际相位对应的页面间跳转，空闲期忽略 */
    private fun handleNavExtra(intent: Intent?) {
        if (!::nav.isInitialized) return
        val dest = when (intent?.getStringExtra(EXTRA_NAV_TARGET)) {
            NAV_TARGET_FOCUS -> R.id.p06PomodoroPage
            NAV_TARGET_BREAK -> R.id.p09RestPage
            NAV_TARGET_REPORT -> R.id.p12RoundReportPage
            NAV_TARGET_REMINDERS -> R.id.p08ReminderCenterPage
            else -> return
        }
        if (nav.currentDestination?.id != dest) nav.navigate(dest)
    }

    companion object {
        const val EXTRA_NAV_TARGET = "com.focusdu.app.extra.NAV_TARGET"
        const val NAV_TARGET_FOCUS = "focus"
        const val NAV_TARGET_BREAK = "break"
        const val NAV_TARGET_REPORT = "report"
        const val NAV_TARGET_REMINDERS = "reminders"
    }
}
