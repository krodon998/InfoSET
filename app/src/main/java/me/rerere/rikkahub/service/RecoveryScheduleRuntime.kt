package me.rerere.rikkahub.service

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.rerere.rikkahub.MAILBOX_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.REMINDER_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.repository.MailboxLetterNotifier
import me.rerere.rikkahub.data.repository.RecoveryAlarmScheduler
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.ReminderNotifier
import me.rerere.rikkahub.data.repository.RuntimePermissionGate
import me.rerere.rikkahub.utils.NotificationUtil
import me.rerere.rikkahub.utils.sendNotification
import org.koin.core.context.GlobalContext

class AndroidRecoveryAlarmScheduler(
    private val context: Context,
) : RecoveryAlarmScheduler {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override fun replace(nextAt: Long?) = schedule(nextAt, false)
    override fun replaceRinging(nextAt: Long?) = schedule(nextAt, true)

    private fun schedule(nextAt: Long?, ringing: Boolean) {
        val intent = alarmIntent(context)
        alarmManager.cancel(intent)
        if (nextAt == null) return
        val triggerAt = maxOf(nextAt, System.currentTimeMillis() + 1_000L)
        if (ringing && (android.os.Build.VERSION.SDK_INT < 31 || alarmManager.canScheduleExactAlarms())) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, intent)
                return
            } catch (_: SecurityException) {
                // Scheduling permission may have changed since the check.
            }
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, intent)
    }

    companion object {
        private const val REQUEST_CODE = 4516

        fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, RecoveryScheduleReceiver::class.java).setAction(RecoveryScheduleReceiver.ACTION_RECONCILE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class AndroidReminderNotifier(
    private val context: Context,
) : ReminderNotifier {
    override fun notify(reminder: ReminderScheduleEntity, occurrenceAt: Long): Boolean {
        val ring = reminder.id.startsWith("life:bell:")
        val channel = if (ring) "infoset.agenda.bell" else REMINDER_NOTIFICATION_CHANNEL_ID
        if (ring && android.os.Build.VERSION.SDK_INT >= 26) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            manager.createNotificationChannel(NotificationChannel(channel, "日程闹钟", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            })
            if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            reminder.id.hashCode(),
            Intent(context, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return context.sendNotification(
            channelId = channel,
            notificationId = (reminder.id + occurrenceAt).hashCode(),
        ) {
            title = if (ring) "日程闹钟" else "InfoSET 提醒"
            content = reminder.title
            autoCancel = true
            category = if (ring) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER
            visibility = NotificationCompat.VISIBILITY_PRIVATE
            this.contentIntent = contentIntent
            useDefaults = !ring
        }
    }
}

class AndroidMailboxLetterNotifier(
    private val context: Context,
) : MailboxLetterNotifier {
    override fun notify(): Boolean {
        val contentIntent = PendingIntent.getActivity(
            context,
            MAILBOX_READY_NOTIFICATION_ID,
            Intent(context, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return context.sendNotification(
            channelId = MAILBOX_NOTIFICATION_CHANNEL_ID,
            notificationId = MAILBOX_READY_NOTIFICATION_ID,
        ) {
            title = "InfoSET 信箱"
            content = "有一封可以拆开的信"
            autoCancel = true
            category = NotificationCompat.CATEGORY_MESSAGE
            visibility = NotificationCompat.VISIBILITY_PRIVATE
            this.contentIntent = contentIntent
            useDefaults = true
        }
    }

    private companion object {
        const val MAILBOX_READY_NOTIFICATION_ID = 4517
    }
}

class AndroidRuntimePermissionGate(
    private val context: Context,
) : RuntimePermissionGate {
    override fun missingPermission(reminder: ReminderScheduleEntity): String? =
        if (NotificationUtil.hasNotificationPermission(context)) {
            null
        } else {
            Manifest.permission.POST_NOTIFICATIONS
        }

    override fun missingMailboxNotificationPermission(): String? =
        if (NotificationUtil.hasNotificationPermission(context)) {
            null
        } else {
            Manifest.permission.POST_NOTIFICATIONS
        }
}

class RecoveryScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RECONCILE && intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                GlobalContext.get().get<RecoverySchedulerRepository>().reconcile(
                    reason = RecoveryReconcileReason.TIMER,
                )
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_RECONCILE = "com.infoset.app.action.RECONCILE_RECOVERY_SCHEDULE"
    }
}
