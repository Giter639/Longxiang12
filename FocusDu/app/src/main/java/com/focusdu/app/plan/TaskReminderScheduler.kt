package com.focusdu.app.plan

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.focusdu.app.FocusDuApp
import com.focusdu.app.MainActivity
import com.focusdu.app.R
import com.focusdu.app.data.db.PlanItemEntity
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TaskReminderScheduler(private val context: Context) {

    fun schedule(item: PlanItemEntity) {
        if (item.completed || item.demo) {
            cancel(item.id)
            return
        }
        val triggerAt = triggerAtMillis(item) ?: run {
            cancel(item.id)
            return
        }
        if (triggerAt <= System.currentTimeMillis()) {
            cancel(item.id)
            return
        }
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        val pending = pendingIntent(item)
        if (Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms()) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun cancel(taskId: Long) {
        val intent = Intent(context, TaskReminderReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            context,
            requestCode(taskId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ) ?: return
        context.getSystemService(AlarmManager::class.java).cancel(pending)
        pending.cancel()
    }

    private fun pendingIntent(item: PlanItemEntity): PendingIntent {
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            putExtra(TaskReminderReceiver.EXTRA_TASK_ID, item.id)
            putExtra(TaskReminderReceiver.EXTRA_TITLE, item.title)
            putExtra(TaskReminderReceiver.EXTRA_NOTE, item.note)
            putExtra(TaskReminderReceiver.EXTRA_TYPE, item.type)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode(item.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun triggerAtMillis(item: PlanItemEntity): Long? = runCatching {
        val date = LocalDate.ofEpochDay(item.dateEpochDay)
        val time = LocalTime.of(
            (item.startMinuteOfDay / 60).coerceIn(0, 23),
            (item.startMinuteOfDay % 60).coerceIn(0, 59),
        )
        date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrNull()

    private fun requestCode(taskId: Long): Int = (taskId xor (taskId ushr 32)).toInt()
}

class TaskReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
        if (taskId <= 0L) return
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank {
            context.getString(R.string.plan_reminder_default_title)
        }
        val note = intent.getStringExtra(EXTRA_NOTE).orEmpty()
        val pending = PendingIntent.getActivity(
            context,
            taskId.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_NAV_TARGET, MainActivity.NAV_TARGET_TASK)
                .putExtra(MainActivity.EXTRA_TASK_ID, taskId)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, FocusDuApp.CHANNEL_TASK_REMINDER)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.plan_reminder_title, title))
            .setContentText(note.ifBlank { context.getString(R.string.plan_reminder_body) })
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    note.ifBlank { context.getString(R.string.plan_reminder_body) },
                ),
            )
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching {
            NotificationManagerCompat.from(context).notify(
                20_000 + (taskId and 0xFFFF).toInt(),
                notification,
            )
        }.onFailure { Log.w(TAG, "Unable to post task reminder", it) }
    }

    companion object {
        private const val TAG = "TaskReminder"
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_TITLE = "task_title"
        const val EXTRA_NOTE = "task_note"
        const val EXTRA_TYPE = "task_type"
    }
}

class TaskReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val app = context.applicationContext as FocusDuApp
        app.container.appScope.launch {
            try {
                app.container.planTaskRepository.scheduleUpcoming()
            } finally {
                pendingResult.finish()
            }
        }
    }
}
