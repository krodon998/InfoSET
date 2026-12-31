package me.rerere.rikkahub.service

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID
import me.rerere.rikkahub.R
import me.rerere.rikkahub.approvalIntent
import me.rerere.rikkahub.conversationIntent
import me.rerere.rikkahub.data.model.ApprovalAddress
import me.rerere.rikkahub.utils.NotificationConfig
import me.rerere.rikkahub.utils.NotificationUtil
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.model.GenerationPhase
import me.rerere.rikkahub.data.model.generationPhase
import me.rerere.rikkahub.utils.cancelNotification
import me.rerere.rikkahub.utils.sendNotification
import java.util.concurrent.ConcurrentHashMap
import kotlin.uuid.Uuid

// Live Update 通知节流间隔：流式输出每个chunk都会触发一次更新，
// notify() 是 binder IPC 且系统本身会对高频更新限流，必须在应用侧节流
private const val LIVE_UPDATE_NOTIFICATION_THROTTLE_MS = 1000L
private const val APPROVAL_TAG = "infoset.chat.approval."

/**
 * 订阅 [AppEventBus] 上的聊天生成事件，负责后台生成相关的系统通知
 * （Live Update 进度通知和生成完成通知）。
 */
class ChatNotificationManager(
    private val context: Application,
    private val appScope: AppScope,
    eventBus: AppEventBus,
    private val settingsStore: SettingsStore,
) {
    private val isForeground = MutableStateFlow(false)
    private val alerts = ConcurrentHashMap<Uuid, Job>()
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val liveUpdateLastSentAt = ConcurrentHashMap<Uuid, Long>()

    init {
        // ProcessLifecycleOwner 要求在主线程注册观察者
        appScope.launch {
            ProcessLifecycleOwner.get().lifecycle.addObserver(
                LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> isForeground.value = true
                        Lifecycle.Event.ON_STOP -> isForeground.value = false
                        else -> {}
                    }
                }
            )
        }
        appScope.launch(Dispatchers.Default) {
            // A killed process may have left alerts behind. Rebuild from live session events only.
            runCatching {
                notifications?.activeNotifications?.forEach { old ->
                    if (old.tag?.startsWith(APPROVAL_TAG) == true) notifications?.cancel(old.tag, old.id)
                }
            }
            eventBus.events.collect { event ->
                when (event) {
                    is AppEvent.ChatGenerationUpdate -> handleGenerationUpdate(event)
                    is AppEvent.ChatGenerationEnded -> handleGenerationEnded(event)
                    else -> {}
                }
            }
        }
    }

    private fun handleGenerationUpdate(event: AppEvent.ChatGenerationUpdate) {
        if (isForeground.value) return
        val settings = settingsStore.settingsFlow.value
        val displaySetting = settings.displaySetting
        if (!displaySetting.enableNotificationOnMessageGeneration) return
        if (!displaySetting.enableLiveUpdateNotification) return

        val now = SystemClock.elapsedRealtime()
        val lastSentAt = liveUpdateLastSentAt[event.conversationId]
        if (lastSentAt != null && now - lastSentAt < LIVE_UPDATE_NOTIFICATION_THROTTLE_MS) return
        liveUpdateLastSentAt[event.conversationId] = now

        sendLiveUpdateNotification(event.conversationId, event.lastMessage, event.senderName)
    }

    private suspend fun handleGenerationEnded(event: AppEvent.ChatGenerationEnded) {
        cancelLiveUpdateNotification(event.conversationId)

        val id = event.conversationId
        alerts.remove(id)?.cancelAndJoin()
        if (isForeground.value || !settingsStore.settingsFlow.value.displaySetting.enableNotificationOnMessageGeneration) return
        val approvals = event.approval
        if (approvals == null) {
            event.contentPreview?.let { sendGenerationDoneNotification(id, event.senderName, it) }
            return
        }
        val tag = APPROVAL_TAG + id
        val job = appScope.launch(Dispatchers.Default, start = CoroutineStart.LAZY) {
            try {
                approvals.combine(isForeground) { target, visible -> target.takeUnless { visible } }
                    .takeWhile { it != null }
                    .collect { target ->
                        if (target != null) runCatching { showApproval(event.senderName, target, tag) }
                    }
            } finally {
                runCatching { notifications?.cancel(tag, 1) }
            }
        }
        alerts[id] = job
        job.invokeOnCompletion { alerts.remove(id, job) }
        job.start()
    }

    @Suppress("MissingPermission")
    private fun showApproval(sender: String, target: ApprovalAddress, tag: String) {
        if (!NotificationUtil.hasNotificationPermission(context)) return
        val settings = settingsStore.settingsFlow.value
        if (!settings.displaySetting.enableNotificationOnMessageGeneration) return
        val preference = settings.infoOsSettings.notifications["chat"]
        val config = NotificationConfig().apply {
            title = sender
            content = context.getString(
                if (preference?.showDetails == false) R.string.infoos_notification_hidden_content
                else R.string.floating_chat_status_awaiting_approval
            )
            visibility = if (preference?.lockScreen == false) NotificationCompat.VISIBILITY_SECRET
                else NotificationCompat.VISIBILITY_PRIVATE
            autoCancel = true
            onlyAlertOnce = true
            category = NotificationCompat.CATEGORY_MESSAGE
            contentIntent = PendingIntent.getActivity(
                context, 0, approvalIntent(context, target),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        val notice = NotificationUtil.buildNotification(context, CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID, config)
        notifications?.notify(tag, 1, notice.build())
    }

    private fun sendGenerationDoneNotification(
        conversationId: Uuid,
        senderName: String,
        contentPreview: String
    ) {
        val preference = settingsStore.settingsFlow.value.infoOsSettings.notifications["chat"]
        context.sendNotification(
            channelId = CHAT_COMPLETED_NOTIFICATION_CHANNEL_ID,
            notificationId = 1
        ) {
            title = senderName
            content = if (preference?.showDetails == false) {
                context.getString(R.string.infoos_notification_hidden_content)
            } else {
                contentPreview
            }
            visibility = when {
                preference?.lockScreen == false -> NotificationCompat.VISIBILITY_SECRET
                preference?.showDetails == false -> NotificationCompat.VISIBILITY_PRIVATE
                else -> NotificationCompat.VISIBILITY_PUBLIC
            }
            autoCancel = true
            useDefaults = true
            category = NotificationCompat.CATEGORY_MESSAGE
            contentIntent = getPendingIntent(context, conversationId)
        }
    }

    private fun sendLiveUpdateNotification(
        conversationId: Uuid,
        lastMessage: UIMessage,
        senderName: String
    ) {
        // 确定当前状态
        val (chipText, statusText, contentText) = determineNotificationContent(lastMessage)
        val preference = settingsStore.settingsFlow.value.infoOsSettings.notifications["chat"]

        context.sendNotification(
            channelId = CHAT_LIVE_UPDATE_NOTIFICATION_CHANNEL_ID,
            // 更新前台服务正在使用的同一条通知，避免重复显示生成进度。
            notificationId = ChatGenerationForegroundService.NOTIFICATION_ID
        ) {
            title = senderName
            content = if (preference?.showDetails == false) {
                context.getString(R.string.infoos_notification_hidden_content)
            } else {
                contentText
            }
            visibility = when {
                preference?.lockScreen == false -> NotificationCompat.VISIBILITY_SECRET
                preference?.showDetails == false -> NotificationCompat.VISIBILITY_PRIVATE
                else -> NotificationCompat.VISIBILITY_PUBLIC
            }
            subText = statusText
            ongoing = true
            onlyAlertOnce = true
            category = NotificationCompat.CATEGORY_PROGRESS
            useBigTextStyle = true
            contentIntent = getPendingIntent(context, conversationId)
            requestPromotedOngoing = true
            shortCriticalText = chipText
        }
    }

    private fun determineNotificationContent(message: UIMessage): Triple<String, String, String> =
        when (val phase = message.generationPhase()) {
            is GenerationPhase.RunningTool -> Triple(
                context.getString(R.string.notification_live_update_chip_tool),
                context.getString(R.string.notification_live_update_tool, phase.toolName),
                "" // Tool arguments may be incomplete, private or sealed.
            )

            is GenerationPhase.Thinking -> Triple(
                context.getString(R.string.notification_live_update_chip_thinking),
                context.getString(R.string.notification_live_update_thinking),
                phase.reasoning.takeLast(200)
            )

            is GenerationPhase.Writing -> Triple(
                context.getString(R.string.notification_live_update_chip_writing),
                context.getString(R.string.notification_live_update_writing),
                phase.text.takeLast(200)
            )

            GenerationPhase.Waiting -> Triple(
                context.getString(R.string.notification_live_update_chip_writing),
                context.getString(R.string.notification_live_update_title),
                ""
            )
        }

    private fun cancelLiveUpdateNotification(conversationId: Uuid) {
        liveUpdateLastSentAt.remove(conversationId)
        // 前台服务持有通知时系统会保留它；启动失败时则清理普通 ongoing 通知。
        context.cancelNotification(ChatGenerationForegroundService.NOTIFICATION_ID)
    }

    private fun getPendingIntent(context: Context, conversationId: Uuid): PendingIntent {
        return PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            conversationIntent(context, conversationId.toString()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }
}
