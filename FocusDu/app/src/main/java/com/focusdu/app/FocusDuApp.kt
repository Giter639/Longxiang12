package com.focusdu.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

class FocusDuApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        container = AppContainer(this)
        container.onAppReady()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_POMODORO,
            "番茄计时",
            NotificationManager.IMPORTANCE_LOW,   // 计时通知保持安静；分级提醒走下方提醒渠道
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)

        // 分级提醒渠道（X34）：IMPORTANCE_HIGH 有声+横幅——认真写题不看屏幕也能听到提醒
        val reminder = NotificationChannel(
            CHANNEL_REMINDER,
            "专注提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 120, 180)
            if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(reminder)

        val taskReminder = NotificationChannel(
            CHANNEL_TASK_REMINDER,
            "计划任务提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "到达计划开始时间时提醒"
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(taskReminder)
    }

    companion object {
        const val CHANNEL_POMODORO = "pomodoro"
        const val CHANNEL_REMINDER = "reminder"
        const val CHANNEL_TASK_REMINDER = "task_reminder"
    }
}

/** 全局访问入口：页面里 (requireActivity().application as FocusDuApp).container */
val Context.focusDuApp: FocusDuApp
    get() = applicationContext as FocusDuApp
