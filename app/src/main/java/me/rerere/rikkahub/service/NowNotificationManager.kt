package me.rerere.rikkahub.service

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.NOW_COMMENT_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.NOW_POST_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.NOW_REACTION_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.utils.sendNotification

/**
 * Android external notifications for InfoSET Now. Internal InfoOS notifications use their own
 * per-App preference and are intentionally not consulted here.
 */
class NowNotificationManager(
    private val context: Application,
    appScope: AppScope,
    eventBus: AppEventBus,
    private val settingsStore: SettingsStore,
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
        appScope.launch(Dispatchers.Default) {
            eventBus.events.collect { event ->
                if (isForeground.value) return@collect
                when (event) {
                    is AppEvent.NowPostPublished -> notifyPost(event)
                    is AppEvent.NowInteractionCreated -> notifyInteraction(event)
                    else -> Unit
                }
            }
        }
    }

    private fun notifyPost(event: AppEvent.NowPostPublished) {
        if (!settingsStore.settingsFlow.value.displaySetting.enableNowPostNotification) return
        notify(
            channelId = NOW_POST_NOTIFICATION_CHANNEL_ID,
            eventId = event.eventId,
            title = event.actorLabel,
            content = "发布了一条新动态",
        )
    }

    private fun notifyInteraction(event: AppEvent.NowInteractionCreated) {
        val display = settingsStore.settingsFlow.value.displaySetting
        val (channel, enabled, content) = when (event.interactionType) {
            DynamicPostInteractionTypes.REACTION -> Triple(
                NOW_REACTION_NOTIFICATION_CHANNEL_ID,
                display.enableNowReactionNotification,
                "回应了你的动态",
            )
            DynamicPostInteractionTypes.COMMENT -> Triple(
                NOW_COMMENT_NOTIFICATION_CHANNEL_ID,
                display.enableNowCommentNotification,
                "评论了你的动态",
            )
            DynamicPostInteractionTypes.REPLY -> Triple(
                NOW_COMMENT_NOTIFICATION_CHANNEL_ID,
                display.enableNowCommentNotification,
                "回复了你的评论",
            )
            else -> return
        }
        if (!enabled) return
        notify(channel, event.eventId, event.actorLabel, content)
    }

    private fun notify(channelId: String, eventId: String, title: String, content: String) {
        val contentIntent = PendingIntent.getActivity(
            context,
            eventId.hashCode(),
            Intent(context, RouteActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.sendNotification(
            channelId = channelId,
            notificationId = eventId.hashCode(),
        ) {
            this.title = title.ifBlank { "Aire" }
            this.content = content
            visibility = NotificationCompat.VISIBILITY_PRIVATE
            category = NotificationCompat.CATEGORY_SOCIAL
            autoCancel = true
            useDefaults = true
            this.contentIntent = contentIntent
        }
    }
}
