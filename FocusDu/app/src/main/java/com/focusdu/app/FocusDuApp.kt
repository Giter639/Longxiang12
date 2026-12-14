package com.focusdu.app

import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle

class FocusDuApp : Application() {

    lateinit var container: AppContainer
        private set
    private var startedActivities = 0
    val isAppVisible: Boolean
        get() = startedActivities > 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                startedActivities++
            }

            override fun onActivityStopped(activity: Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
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

        val reminderVoice = NotificationChannel(
            CHANNEL_REMINDER_VOICE,
            getString(R.string.notification_channel_voice_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notification_channel_voice_description)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 180, 120, 180)
            setSound(null, null)
            if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(reminderVoice)

        val taskReminder = NotificationChannel(
            CHANNEL_TASK_REMINDER,
            "计划任务提醒",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "到达计划开始时间时提醒"
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(taskReminder)

        val cameraMove = NotificationChannel(
            CHANNEL_CAMERA_MOVE,
            getString(R.string.notification_channel_camera_move_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notification_channel_camera_move_description)
            enableVibration(false)
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)?.let { sound ->
                setSound(
                    sound,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
            if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(cameraMove)

        val cameraMoveVoice = NotificationChannel(
            CHANNEL_CAMERA_MOVE_VOICE,
            getString(R.string.notification_channel_camera_move_voice_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = getString(R.string.notification_channel_camera_move_voice_description)
            enableVibration(false)
            setSound(null, null)
            if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(false)
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(cameraMoveVoice)
    }

    companion object {
        const val CHANNEL_POMODORO = "pomodoro"
        const val CHANNEL_REMINDER = "reminder"
        const val CHANNEL_REMINDER_VOICE = "reminder_voice_v2"
        const val CHANNEL_TASK_REMINDER = "task_reminder"
        const val CHANNEL_CAMERA_MOVE = "camera_move"
        const val CHANNEL_CAMERA_MOVE_VOICE = "camera_move_voice_v2"
    }
}

/** 全局访问入口：页面里 (requireActivity().application as FocusDuApp).container */
val Context.focusDuApp: FocusDuApp
    get() = applicationContext as FocusDuApp
