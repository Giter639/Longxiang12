package com.focusdu.app.pomodoro

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.focusdu.app.FocusDuApp
import com.focusdu.app.MainActivity
import com.focusdu.app.R
import com.focusdu.app.reminder.ReminderAction
import com.focusdu.app.reminder.ReminderDecision
import com.focusdu.app.reminder.ReminderMessageResolver
import com.focusdu.app.reminder.RiskLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * T3-02 计时前台服务：息屏续计（引擎用单调时钟，服务只负责保活与通知）、
 * 相位变化刷通知、轮次结束后触发报告生成（T6-01 验收：结束 3s 内出报告）。
 */
class PomodoroService : Service() {

    private val container get() = (application as FocusDuApp).container
    private var observeJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> container.pomodoroEngine.pause()
            ACTION_RESUME -> container.pomodoroEngine.resume()
            ACTION_GIVE_UP -> container.appScope.launch { container.pomodoroEngine.giveUp() }
            else -> {
                startForegroundSafely()
                if (observeJob == null) observeState()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        super.onDestroy()
    }

    private fun observeState() {
        observeJob = container.appScope.launch {
            container.pomodoroEngine.state.collect { s ->
                NotificationManagerCompat.from(this@PomodoroService)
                    .notify(NOTIF_ID, buildNotification(s))
                if (s.phase == Phase.FINISHED && s.sessionId > 0) {
                    container.reportGenerator.generate(s.sessionId)
                    stopSelf()
                }
            }
        }
        observeReminders()
    }

    /**
     * X34：分级提醒发声。只对引擎真正放行的 REMIND 决策发通知（走高优先级提醒渠道，
     * 有声+震动+横幅）——静默/延后/冷却压制等决策天然无声；写题不看屏幕也能听到。
     * decisions 是累积列表流：用 seenReminderIds 只对新增条目发一次。
     */
    private val seenReminderIds = mutableSetOf<String>()

    private fun observeReminders() {
        container.appScope.launch {
            container.reminderEngine.decisions.collect { list ->
                if (list.isEmpty()) {
                    seenReminderIds.clear()   // 新一轮已清空
                    return@collect
                }
                list.filter { it.action == ReminderAction.REMIND && it.reminderId != null }
                    .filter { seenReminderIds.add(it.reminderId!!) }
                    .forEach { postReminderNotification(it) }
            }
        }
    }

    private fun postReminderNotification(d: ReminderDecision) {
        val persona = container.reminderPreferences.persona.value
        val scenario = ReminderMessageResolver.scenario(d.event)
        val message = getString(ReminderMessageResolver.resourceId(scenario, persona))
        val voiceStarted = container.reminderVoicePlayer.speak(message)
        val channel = if (voiceStarted) {
            FocusDuApp.CHANNEL_REMINDER_VOICE
        } else {
            FocusDuApp.CHANNEL_REMINDER
        }
        val category = getString(
            ReminderMessageResolver.titleResourceId(scenario),
        )
        val contentIntent = android.app.PendingIntent.getActivity(
            this, REQUEST_CODE_REMINDER,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_NAV_TARGET, MainActivity.NAV_TARGET_REMINDERS)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.reminder_notif_title_fmt, category))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(this)
                .notify(NOTIF_ID_REMINDER_BASE + (d.reminderId!!.hashCode() and 0xFFFF), notification)
        }   // 未授予通知权限时静默丢弃（引导页已引导授权）
    }

    private fun startForegroundSafely() {
        val notification = buildNotification(container.pomodoroEngine.state.value)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(s: PomodoroState): Notification {
        val text = when (s.phase) {
            Phase.FOCUS -> "专注中 · 剩余 ${fmt(s.focusRemainingMs)}"
            Phase.FOCUS_PAUSED -> "已暂停 · 已专注 ${fmt(s.focusElapsedMs)}"
            Phase.BREAK -> "休息中 · 剩余 ${fmt(s.breakRemainingMs)}"
            Phase.FINISHED -> "本轮完成，报告已生成"
            Phase.IDLE -> "准备开始"
        }
        val pauseResume = if (s.phase == Phase.FOCUS) {
            action(ACTION_PAUSE, "暂停")
        } else {
            action(ACTION_RESUME, "继续")
        }
        return NotificationCompat.Builder(this, FocusDuApp.CHANNEL_POMODORO)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(contentIntent(s))   // 点击通知回到对应页面（X30 补：此前通知点击无任何反应）
            .setAutoCancel(s.phase == Phase.FINISHED)
            .setOnlyAlertOnce(true)
            .setOngoing(s.phase == Phase.FOCUS || s.phase == Phase.BREAK)
            .addAction(0, pauseResume.first, pauseResume.second)
            .addAction(0, "放弃本轮", actionIntent(ACTION_GIVE_UP))
            .build()
    }

    /**
     * 点击通知的落点按相位分流：专注/暂停 → P06 番茄钟，休息 → P09 休息页，
     * 结束 → P12 本轮报告。单实例 MainActivity 经 extra 在 onNewIntent 里完成跳转。
     */
    private fun contentIntent(s: PomodoroState): PendingIntent =
        PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_NAV_TARGET, navTargetFor(s))
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun navTargetFor(s: PomodoroState): String = when (s.phase) {
        Phase.FOCUS, Phase.FOCUS_PAUSED -> MainActivity.NAV_TARGET_FOCUS
        Phase.BREAK -> MainActivity.NAV_TARGET_BREAK
        else -> MainActivity.NAV_TARGET_REPORT
    }

    private fun action(action: String, label: String) = label to actionIntent(action)

    private fun actionIntent(action: String): PendingIntent =
        PendingIntent.getService(
            this, action.hashCode(),
            Intent(this, PomodoroService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun fmt(ms: Long): String {
        val total = ms / 1000
        return "%02d:%02d".format(total / 60, total % 60)
    }

    companion object {
        const val ACTION_START = "com.focusdu.app.action.START"
        const val ACTION_PAUSE = "com.focusdu.app.action.PAUSE"
        const val ACTION_RESUME = "com.focusdu.app.action.RESUME"
        const val ACTION_GIVE_UP = "com.focusdu.app.action.GIVE_UP"
        const val NOTIF_ID = 1001
        const val REQUEST_CODE_REMINDER = 2001
        const val NOTIF_ID_REMINDER_BASE = 2000
    }
}
