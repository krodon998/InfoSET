package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import org.koin.compose.koinInject

private const val DefaultSharedStateDuration = 60L * 60_000L

@Composable
internal fun MomentSharedStateEditor(authorLabel: String) {
    val repo = koinInject<SharedStateRepository>()
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    var mood by rememberSaveable { mutableStateOf("") }
    var moment by rememberSaveable { mutableStateOf("") }
    var originalMood by rememberSaveable { mutableStateOf<String?>(null) }
    var originalMoment by rememberSaveable { mutableStateOf<String?>(null) }
    var durationMs by rememberSaveable { mutableLongStateOf(DefaultSharedStateDuration) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }

    suspend fun reload() {
        val snapshot = repo.snapshot(INFOSET_USER_ACTOR_ID)
        originalMood = snapshot.mood?.value
        originalMoment = snapshot.moment?.value
        mood = originalMood.orEmpty()
        moment = originalMoment.orEmpty()
        durationMs = snapshot.defaultDurationMs ?: DefaultSharedStateDuration
    }

    QuietAction("我的状态", {
        failed = false
        open = true
    })

    LaunchedEffect(open) {
        if (!open) return@LaunchedEffect
        loading = true
        failed = false
        try {
            reload()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    if (!open) return

    if (historyOpen) {
        SharedStateHistoryDialog(
            repo = repo,
            actorId = INFOSET_USER_ACTOR_ID,
            title = "我的状态历史",
            partnerView = false,
            onDismiss = { historyOpen = false },
        )
        return
    }

    fun end(kind: String) {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                repo.end(INFOSET_USER_ACTOR_ID, kind)
                reload()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { if (!saving) open = false },
        title = { IText("我的 Mood + Moment", Infoset.type.title) },
        text = {
            Column {
                IText("心情与此刻是两个独立状态；保存时共用一次持续时间。", Infoset.type.bodySmall)
                OutlinedTextField(
                    value = mood,
                    onValueChange = { mood = it },
                    enabled = !loading && !saving,
                    label = { IText("Mood · 心情", Infoset.type.bodySmall) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (originalMood != null) {
                    QuietAction("结束当前心情", { end(SharedStateKinds.MOOD) }, enabled = !loading && !saving)
                }
                OutlinedTextField(
                    value = moment,
                    onValueChange = { moment = it },
                    enabled = !loading && !saving,
                    label = { IText("Moment · 正在做 / 想什么", Infoset.type.bodySmall) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (originalMoment != null) {
                    QuietAction("结束当前此刻", { end(SharedStateKinds.MOMENT) }, enabled = !loading && !saving)
                }
                QuietAction("查看状态历史", { historyOpen = true }, enabled = !loading && !saving)
                IText("持续时间", Infoset.type.bodySmall)
                listOf(
                    listOf(30L * 60_000L to "30 分钟", 60L * 60_000L to "1 小时"),
                    listOf(4L * 60L * 60_000L to "4 小时", 12L * 60L * 60_000L to "12 小时"),
                ).forEach { choices ->
                    Row {
                        choices.forEach { (value, label) ->
                            QuietAction(if (durationMs == value) "· $label ·" else label, { durationMs = value }, enabled = !loading && !saving)
                        }
                    }
                }
                if (loading) IText("正在读取当前状态…", Infoset.type.bodySmall)
                if (failed) IText("状态没有保存，请重试。", Infoset.type.bodySmall)
            }
        },
        confirmButton = {
            QuietAction("保存", {
                val nextMood = mood.trim()
                val nextMoment = moment.trim()
                val moodChange = nextMood.takeIf { it.isNotEmpty() && it != originalMood }
                val momentChange = nextMoment.takeIf { it.isNotEmpty() && it != originalMoment }
                if (moodChange == null && momentChange == null) {
                    open = false
                } else if (!saving) {
                    saving = true
                    failed = false
                    scope.launch {
                        try {
                            repo.update(
                                actorId = INFOSET_USER_ACTOR_ID,
                                actorLabel = authorLabel.ifBlank { "我" },
                                mood = moodChange,
                                moment = momentChange,
                                durationMs = durationMs,
                                source = "USER_UI",
                            )
                            open = false
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            saving = false
                        }
                    }
                }
            }, enabled = !loading && !saving && (mood.isNotBlank() || moment.isNotBlank()))
        },
        dismissButton = { QuietAction("取消", { open = false }, enabled = !saving) },
    )
}


@Composable
private fun SharedStateHistoryDialog(
    repo: SharedStateRepository,
    actorId: String,
    title: String,
    partnerView: Boolean,
    onDismiss: () -> Unit,
) {
    val rows by remember(repo, actorId) {
        repo.observeHistory(actorId, limit = 100)
    }.collectAsStateWithLifecycle(initialValue = null)
    val visibleRows = rows?.filter { !partnerView || it.visibleToPartner }

    AlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = onDismiss,
        title = { IText(title, Infoset.type.title) },
        text = {
            when {
                visibleRows == null -> IText("正在读取…", Infoset.type.bodySmall)
                visibleRows.isEmpty() -> IText("还没有可查看的状态历史。", Infoset.type.bodySmall)
                else -> LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(visibleRows, key = { it.id }) { row ->
                        SharedStateHistoryRow(row)
                    }
                }
            }
        },
        confirmButton = { QuietAction("返回", onDismiss) },
    )
}

@Composable
private fun SharedStateHistoryRow(row: SharedStateEventEntity) {
    val ended = row.endedAt ?: row.expectedEndAt
    Column(Modifier.fillMaxWidth()) {
        IText(
            when (row.kind) {
                SharedStateKinds.MOOD -> listOfNotNull(row.emoji, "Mood", row.value).joinToString(" · ")
                else -> "Moment · " + row.value
            },
            Infoset.type.body,
        )
        IText(
            sharedStateHistoryTime(row.startedAt) + " → " + sharedStateHistoryTime(ended),
            Infoset.type.bodySmall,
        )
    }
}

private fun sharedStateHistoryTime(value: Long): String =
    java.text.SimpleDateFormat("MM.dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(value))


@Composable
internal fun MomentSharedStateSummary(
    userLabel: String,
) {
    val repo = koinInject<SharedStateRepository>()
    val settings = LocalSettings.current
    val assistantId = settings.assistantId.toString()
    val assistantLabel = settings.assistants.firstOrNull { it.id == settings.assistantId }?.name?.ifBlank { "Aire" } ?: "Aire"
    var partnerHistoryOpen by rememberSaveable { mutableStateOf(false) }
    val userRows by remember(repo) {
        repo.observeHistory(INFOSET_USER_ACTOR_ID, limit = 20)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val assistantRows by remember(repo, assistantId) {
        repo.observeHistory(assistantId, limit = 20)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun active(rows: List<SharedStateEventEntity>, kind: String, partnerView: Boolean): SharedStateEventEntity? =
        rows.firstOrNull {
            it.kind == kind &&
                it.endedAt == null &&
                it.expectedEndAt > now &&
                (!partnerView || it.visibleToPartner)
        }

    val userMood = active(userRows, SharedStateKinds.MOOD, partnerView = false)
    val userMoment = active(userRows, SharedStateKinds.MOMENT, partnerView = false)
    val aireMood = active(assistantRows, SharedStateKinds.MOOD, partnerView = true)
    val aireMoment = active(assistantRows, SharedStateKinds.MOMENT, partnerView = true)
    val nextExpiry = listOfNotNull(
        userMood?.expectedEndAt,
        userMoment?.expectedEndAt,
        aireMood?.expectedEndAt,
        aireMoment?.expectedEndAt,
    ).minOrNull()

    LaunchedEffect(nextExpiry) {
        val target = nextExpiry ?: return@LaunchedEffect
        delay((target - System.currentTimeMillis()).coerceAtLeast(1L))
        now = System.currentTimeMillis()
    }

    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SharedStateSummaryActor(
            label = userLabel.ifBlank { "我" },
            mood = userMood,
            moment = userMoment,
            modifier = Modifier.weight(1f),
        )
        SharedStateSummaryActor(
            label = assistantLabel,
            mood = aireMood,
            moment = aireMoment,
            modifier = Modifier.weight(1f),
        )
    }
    QuietAction("$assistantLabel 的状态历史", { partnerHistoryOpen = true }, color = Infoset.palette.ink2)
    if (partnerHistoryOpen) {
        SharedStateHistoryDialog(
            repo = repo,
            actorId = assistantId,
            title = "$assistantLabel 的状态历史",
            partnerView = true,
            onDismiss = { partnerHistoryOpen = false },
        )
    }
}

@Composable
private fun SharedStateSummaryActor(
    label: String,
    mood: SharedStateEventEntity?,
    moment: SharedStateEventEntity?,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Mono(label.uppercase(), micro = true)
        IText(
            mood?.let { listOfNotNull(it.emoji, it.value).joinToString(" ") } ?: "Mood · 暂无",
            Infoset.type.bodySmall,
            maxLines = 1,
        )
        IText(
            moment?.let { "Moment · " + it.value } ?: "Moment · 暂无",
            Infoset.type.bodySmall,
            maxLines = 2,
        )
    }
}
