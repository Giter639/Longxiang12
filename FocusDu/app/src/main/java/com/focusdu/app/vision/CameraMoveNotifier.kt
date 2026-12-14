package com.focusdu.app.vision

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.focusdu.app.FocusDuApp
import com.focusdu.app.MainActivity
import com.focusdu.app.R
import com.focusdu.app.reminder.ReminderMessageResolver
import com.focusdu.app.reminder.ReminderPreferences
import com.focusdu.app.reminder.ReminderScenario
import com.focusdu.app.reminder.ReminderVoicePlayer

/**
 * Sound + notification for a camera mount change.
 *
 * The high notification channel is primary and works with the app in the background. If the
 * notification permission/channel is disabled while the app is visible, a two-tone fallback cue
 * is played directly so the warning is not silent.
 */
class CameraMoveNotifier(
    context: Context,
    private val reminderPreferences: ReminderPreferences,
    private val voicePlayer: ReminderVoicePlayer,
) {
    private val appContext = context.applicationContext
    private val app = appContext as FocusDuApp
    private val handler = Handler(Looper.getMainLooper())
    private var activeTone: ToneGenerator? = null

    fun notifyMovement() {
        val voiceText = appContext.getString(
            ReminderMessageResolver.resourceId(
                ReminderScenario.CAMERA_MOVED,
                reminderPreferences.persona.value,
            ),
        )
        val voiceStarted = voicePlayer.speak(voiceText)
        val channel = if (voiceStarted) {
            FocusDuApp.CHANNEL_CAMERA_MOVE_VOICE
        } else {
            FocusDuApp.CHANNEL_CAMERA_MOVE
        }
        if (notificationsUsable(channel)) {
            postNotification(channel, voiceText)
        } else if (!voiceStarted && app.isAppVisible && soundAllowed()) {
            playShortCue()
        }
    }

    fun clear() {
        NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
        handler.removeCallbacksAndMessages(null)
        activeTone?.release()
        activeTone = null
    }

    private fun notificationsUsable(channelId: String): Boolean {
        if (!NotificationManagerCompat.from(appContext).areNotificationsEnabled()) return false
        val channel = appContext.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(channelId)
        return channel?.importance?.let { it != NotificationManager.IMPORTANCE_NONE } == true
    }

    private fun postNotification(channelId: String, body: String) {
        val contentIntent = PendingIntent.getActivity(
            appContext,
            REQUEST_CODE,
            Intent(appContext, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_NAV_TARGET, MainActivity.NAV_TARGET_CALIBRATION)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val category = appContext.getString(
            ReminderMessageResolver.titleResourceId(ReminderScenario.CAMERA_MOVED),
        )
        val title = appContext.getString(R.string.reminder_notif_title_fmt, category)
        val notification = NotificationCompat.Builder(appContext, channelId)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(contentIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
        }
    }

    private fun playShortCue() {
        activeTone?.release()
        val tone = runCatching {
            ToneGenerator(AudioManager.STREAM_NOTIFICATION, TONE_VOLUME)
        }.getOrNull() ?: return
        activeTone = tone
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, FIRST_TONE_MS)
        handler.postDelayed(
            { if (activeTone === tone) tone.startTone(ToneGenerator.TONE_PROP_BEEP2, SECOND_TONE_MS) },
            SECOND_TONE_DELAY_MS,
        )
        handler.postDelayed(
            {
                if (activeTone === tone) {
                    tone.release()
                    activeTone = null
                }
            },
            RELEASE_DELAY_MS,
        )
    }

    private fun soundAllowed(): Boolean {
        val audioManager = appContext.getSystemService(AudioManager::class.java)
        if (audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT) return false
        val notificationManager = appContext.getSystemService(NotificationManager::class.java)
        return notificationManager.currentInterruptionFilter !=
            NotificationManager.INTERRUPTION_FILTER_NONE
    }

    private companion object {
        const val NOTIFICATION_ID = 3101
        const val REQUEST_CODE = 3102
        const val TONE_VOLUME = 75
        const val FIRST_TONE_MS = 160
        const val SECOND_TONE_DELAY_MS = 220L
        const val SECOND_TONE_MS = 190
        const val RELEASE_DELAY_MS = 650L
    }
}
