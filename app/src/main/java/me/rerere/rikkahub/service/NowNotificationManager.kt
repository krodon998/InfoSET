package me.rerere.rikkahub.service

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.NOW_COMMENT_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.NOW_POST_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.NOW_REACTION_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.utils.sendNotification

/**
 * Android-side notifications for InfoSET Now/Moment.
 *
 * Internal InfoOS notification preferences are deliberately not read here: Android channel state
 * and POST_NOTIFICATIONS are the external notification source of truth.
 */
class NowNotificationManager(
    private val context: Application,
    appScope: AppScope,
    eventBus: AppEventBus,
) {
    private val isForeground = MutableStateFlow(false)

    init {
        appScope.launch {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> isForeground.value = true
                        Lifecycle.Event.ON_STOP -> isForeground.value = false
                        else -> Unit
                    }
                }
            )
        }
        appScope.launch {
            eventBus.events.collect { event ->
                if (event is AppEvent.NowActivity) handle(event)
            }
        }
    }

    private fun handle(event: AppEvent.NowActivity) {
        if (isForeground.value) return
        if (event.targetActorId != INFOSET_USER_ACTOR_ID) return
        if (event.actorId == INFOSET_USER_ACTOR_ID) return

        val channel = when (event.kind) {
            "POST" -> NOW_POST_NOTIFICATION_CHANNEL_ID
            "COMMENT", "REPLY" -> NOW_COMMENT_NOTIFICATION_CHANNEL_ID
            "REACTION" -> NOW_REACTION_NOTIFICATION_CHANNEL_ID
            else -> return
        }
        val content = when (event.kind) {
            "POST" -> "${event.actorLabel} 发布了一条新动态"
            "COMMENT" -> "${event.actorLabel} 评论了你的动态"
            "REPLY" -> "${event.actorLabel} 回复了你"
            "REACTION" -> "${event.actorLabel} 对你的动态做了回应"
            else -> return
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            event.eventId.hashCode(),
            Intent(context, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        context.sendNotification(
            channelId = channel,
            notificationId = event.eventId.hashCode(),
        ) {
            title = "此刻"
            this.content = content
            autoCancel = true
            category = NotificationCompat.CATEGORY_SOCIAL
            visibility = NotificationCompat.VISIBILITY_PRIVATE
            this.contentIntent = contentIntent
            useDefaults = true
        }
    }
}
