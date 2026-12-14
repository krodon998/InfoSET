package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.InfoOsNotificationPreference
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.dao.MomentNotificationRow
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun MomentNotificationCenter(
    onOpenMoment: (String) -> Unit,
) {
    val posts = koinInject<DynamicPostRepository>()
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val preference = settings.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
    val rows by remember(posts) { posts.observeNotificationRows() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val visible = rows.filter { preference.categoryEnabled(it.categoryKey()) }
    val unread = if (preference.enabled) visible.count { it.createdAt > preference.lastSeenAt } else 0
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }

    QuietAction(
        if (unread > 0) "通知 · $unread" else "通知",
        { open = true },
    )

    LaunchedEffect(open) {
        if (!open || !preference.enabled) return@LaunchedEffect
        val seenAt = System.currentTimeMillis()
        settingsStore.update { current ->
            val currentPreference = current.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
            current.copy(
                infoOsSettings = current.infoOsSettings.copy(
                    notifications = current.infoOsSettings.notifications +
                        ("now" to currentPreference.copy(lastSeenAt = maxOf(currentPreference.lastSeenAt, seenAt)))
                )
            )
        }
    }

    if (!open) return

    fun updatePreference(transform: (InfoOsNotificationPreference) -> InfoOsNotificationPreference) {
        scope.launch {
            settingsStore.update { current ->
                val currentPreference = current.infoOsSettings.notifications["now"] ?: InfoOsNotificationPreference()
                current.copy(
                    infoOsSettings = current.infoOsSettings.copy(
                        notifications = current.infoOsSettings.notifications + ("now" to transform(currentPreference))
                    )
                )
            }
        }
    }

    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { open = false },
        title = { IText("此刻通知", Infoset.type.title) },
        text = {
            Column {
                QuietAction(
                    "内部提醒 · " + if (preference.enabled) "开" else "关",
                    { updatePreference { it.copy(enabled = !it.enabled) } },
                )
                listOf(
                    "new_post" to "新动态",
                    "comment" to "评论与回复",
                    "reaction" to "Reaction",
                ).forEach { (key, label) ->
                    QuietAction(
                        "$label · " + if (preference.categoryEnabled(key)) "开" else "关",
                        {
                            updatePreference {
                                it.copy(categories = it.categories + (key to !it.categoryEnabled(key)))
                            }
                        },
                        enabled = preference.enabled,
                    )
                }
                IText("这些开关只控制 InfoSET 内部提醒，不改 Android 通知渠道。", Infoset.type.bodySmall)
                if (!preference.enabled) {
                    IText("内部提醒已关闭。", Infoset.type.bodySmall)
                } else if (visible.isEmpty()) {
                    IText("还没有此刻通知。", Infoset.type.bodySmall)
                } else {
                    FadingColumn(Modifier.heightIn(max = 360.dp)) {
                        items(visible, key = { it.id }) { row ->
                            QuietAction(
                                row.notificationLabel(),
                                {
                                    open = false
                                    onOpenMoment(row.postId)
                                },
                            )
                            Mono(momentNotificationTime.format(Date(row.createdAt)), micro = true)
                        }
                    }
                }
            }
        },
        confirmButton = { QuietAction("关闭", { open = false }) },
    )
}

private fun MomentNotificationRow.categoryKey(): String = when (kind) {
    "NEW_POST" -> "new_post"
    "REACTION" -> "reaction"
    else -> "comment"
}

private fun MomentNotificationRow.notificationLabel(): String = when (kind) {
    "NEW_POST" -> "$actorLabel 发布了新动态"
    "REACTION" -> "$actorLabel 回应了你的动态"
    "REPLY" -> "$actorLabel 回复了你的评论"
    else -> "$actorLabel 评论了你的动态"
}

private val momentNotificationTime = SimpleDateFormat("MM.dd HH:mm", Locale.getDefault())
