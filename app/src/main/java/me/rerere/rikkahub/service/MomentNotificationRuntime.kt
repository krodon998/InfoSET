package me.rerere.rikkahub.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import me.rerere.rikkahub.MOMENT_COMMENT_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.MOMENT_POST_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.MOMENT_REACTION_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.DynamicPostNotificationKind
import me.rerere.rikkahub.data.repository.DynamicPostNotifier
import me.rerere.rikkahub.utils.sendNotification

/**
 * Android external notifications for 「此刻」.
 *
 * This layer deliberately does not read InfoSET's internal notification preference. Android
 * permission and NotificationChannel state remain the system-level authority for external alerts.
 */
class AndroidDynamicPostNotifier(
    private val context: Context,
) : DynamicPostNotifier {
    override fun notify(kind: DynamicPostNotificationKind, actorLabel: String): Boolean {
        val channelId = when (kind) {
            DynamicPostNotificationKind.NEW_POST -> MOMENT_POST_NOTIFICATION_CHANNEL_ID
            DynamicPostNotificationKind.COMMENT -> MOMENT_COMMENT_NOTIFICATION_CHANNEL_ID
            DynamicPostNotificationKind.REACTION -> MOMENT_REACTION_NOTIFICATION_CHANNEL_ID
        }
        val content = when (kind) {
            DynamicPostNotificationKind.NEW_POST -> "$actorLabel 发布了新动态"
            DynamicPostNotificationKind.COMMENT -> "$actorLabel 留下了评论或回复"
            DynamicPostNotificationKind.REACTION -> "$actorLabel 回应了你的动态"
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            channelId.hashCode(),
            Intent(context, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return context.sendNotification(
            channelId = channelId,
            notificationId = (channelId + System.nanoTime()).hashCode(),
        ) {
            title = "InfoSET · 此刻"
            this.content = content
            autoCancel = true
            category = NotificationCompat.CATEGORY_SOCIAL
            visibility = NotificationCompat.VISIBILITY_PRIVATE
            this.contentIntent = contentIntent
        }
    }
}
