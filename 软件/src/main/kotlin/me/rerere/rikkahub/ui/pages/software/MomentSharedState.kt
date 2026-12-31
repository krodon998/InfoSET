package me.rerere.rikkahub.ui.pages.software

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.key
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.db.entity.SharedStateEventEntity
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.IdentityDot
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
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

    SoftwareAlertDialog(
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
                            DurationChoice(label, durationMs == value, !loading && !saving) { durationMs = value }
                        }
                    }
                }
                if (loading) me.rerere.ui.toast.QuietLoading("读取当前状态")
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
        repo.observeHistory(actorId, limit = Int.MAX_VALUE)
    }.collectAsStateWithLifecycle(initialValue = null)
    val visibleRows = rows?.filter { !partnerView || it.visibleToPartner }

    SoftwareAlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = onDismiss,
        title = { IText(title, Infoset.type.title) },
        text = {
            when {
                visibleRows == null -> me.rerere.ui.toast.QuietLoading("读取状态历史")
                visibleRows.isEmpty() -> IText("还没有可查看的状态历史。", Infoset.type.bodySmall)
                else -> FadingColumn(Modifier.heightIn(max = 440.dp)) {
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
private fun SharedStateHistoryRow(row: SharedStateEventEntity, delivery: String? = null) {
    val ended = row.endedAt ?: row.expectedEndAt
    Column(Modifier.fillMaxWidth()) {
        IText(
            when (row.kind) {
                SharedStateKinds.MOOD -> listOfNotNull(row.emoji, "Mood", row.value).joinToString(" · ")
                else -> "Moment · " + row.value
            },
            Infoset.type.body,
        )
        if (delivery != null) IText(delivery, Infoset.type.bodySmall)
        IText(
            sharedStateHistoryTime(row.startedAt) + " → " + sharedStateHistoryTime(ended),
            Infoset.type.bodySmall,
        )
    }
}

private fun sharedStateHistoryTime(value: Long): String =
    java.text.SimpleDateFormat("MM.dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(value))

// Draw against the taller column's measured bounds. A spacer measured from the other
// column's intrinsic text height can end mid-group with narrow screens or large fonts.
@Composable
private fun Modifier.stateDivider(): Modifier {
    val color = Infoset.palette.accent.copy(alpha = .6f)
    return fillMaxWidth().drawBehind {
        drawLine(color, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx())
    }
}

@Composable
internal fun MomentSharedStateSummary(
    userLabel: String,
) {
    val repo = koinInject<SharedStateRepository>()
    val settings = LocalSettings.current
    val assistant = settings.getCurrentAssistant()
    val assistantId = assistant.id.toString()
    val assistantLabel = assistant.name.ifBlank { "Aire" }
    val mine by remember(repo) { repo.observeCurrent(INFOSET_USER_ACTOR_ID, false) }.collectAsStateWithLifecycle(null)
    val theirs by remember(
        repo,
        assistantId
    ) { repo.observeCurrent(assistantId, true) }.collectAsStateWithLifecycle(null)
    val userMood = mine?.mood
    val userMoment = mine?.moment
    val aireMood = theirs?.mood
    val aireMoment = theirs?.moment
    var open by rememberSaveable(assistantId) { mutableStateOf(false) }
    val p = Infoset.palette
    Column(
        Modifier
            .fillMaxWidth()
            .testTag("moment.sharedState")
            .clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(p.sheet, p.accent.copy(alpha = .07f), p.sheet)))
            .drawBehind {
                for (index in 0..1) {
                    val at = Offset(size.width * (.24f + index * .52f), size.height * 1.52f)
                    for (i in 0..2) {
                        drawCircle(
                            p.accent.copy(alpha = .10f - i * .023f),
                            size.height * (.78f + i * .18f),
                            at,
                            style = Stroke(.8.dp.toPx())
                        )
                    }
                }
            }
            .border(.75.dp, p.lineFaint, RoundedCornerShape(20.dp))
            .clickable(role = Role.Button, onClickLabel = "查看和编辑状态") { open = true }
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.stateDivider(),
            horizontalArrangement = Arrangement.spacedBy(29.dp),
        ) {
            SharedStateSummaryActor(
                label = assistantLabel.ifBlank { "你" },
                aire = true,
                mood = aireMood,
                moment = aireMoment,
                modifier = Modifier.weight(1f),
            )
            SharedStateSummaryActor(
                label = userLabel.ifBlank { "我" },
                aire = false,
                mood = userMood,
                moment = userMoment,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (open && mine != null && theirs != null) key(assistantId) {
        val userRows by remember(repo) {
            repo.observeHistory(INFOSET_USER_ACTOR_ID, limit = Int.MAX_VALUE)
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val assistantRows by remember(repo, assistantId) {
            repo.observeHistory(assistantId, limit = Int.MAX_VALUE)
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val receipts by remember(repo, assistantId) {
            repo.observeNotices(assistantId)
        }.collectAsStateWithLifecycle(initialValue = emptyList())
        val partnerRows = remember(assistantRows) { assistantRows.filter { it.visibleToPartner } }
        SharedStateOverviewDialog(
            assistantMood = aireMood,
            assistantMoment = aireMoment,
            repo = repo,
            authorLabel = userLabel.ifBlank { "我" },
            assistantLabel = assistantLabel,
            delivery = remember(receipts) { receipts.associate { it.eventId to it.status } },
            userRows = userRows,
            assistantRows = partnerRows,
            activeMood = userMood,
            activeMoment = userMoment,
            onDismiss = { open = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SharedStateOverviewDialog(
    assistantMood: SharedStateEventEntity?,
    assistantMoment: SharedStateEventEntity?,
    repo: SharedStateRepository,
    authorLabel: String,
    assistantLabel: String,
    delivery: Map<String, String>,
    userRows: List<SharedStateEventEntity>,
    assistantRows: List<SharedStateEventEntity>,
    activeMood: SharedStateEventEntity?,
    activeMoment: SharedStateEventEntity?,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mood by rememberSaveable(activeMood?.id) { mutableStateOf(activeMood?.value.orEmpty()) }
    var moment by rememberSaveable(activeMoment?.id) { mutableStateOf(activeMoment?.value.orEmpty()) }
    var durationMs by rememberSaveable { mutableLongStateOf(DefaultSharedStateDuration) }
    var initialDurationMs by rememberSaveable { mutableLongStateOf(DefaultSharedStateDuration) }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var customDurationOpen by rememberSaveable { mutableStateOf(false) }
    var customDurationValue by rememberSaveable { mutableStateOf("1") }
    var customDurationHours by rememberSaveable { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        runCatching { repo.snapshot(INFOSET_USER_ACTOR_ID).defaultDurationMs }
            .getOrNull()
            ?.let {
                durationMs = it
                initialDurationMs = it
            }
    }

    fun save() {
        if (saving) return
        saving = true
        failed = false
        scope.launch {
            try {
                val nextMood = mood.trim()
                val nextMoment = moment.trim()
                if (activeMood != null && nextMood.isEmpty()) {
                    repo.end(INFOSET_USER_ACTOR_ID, SharedStateKinds.MOOD)
                }
                if (activeMoment != null && nextMoment.isEmpty()) {
                    repo.end(INFOSET_USER_ACTOR_ID, SharedStateKinds.MOMENT)
                }
                var moodChange = nextMood.takeIf { it.isNotEmpty() && it != activeMood?.value }
                var momentChange = nextMoment.takeIf { it.isNotEmpty() && it != activeMoment?.value }
                if (durationMs != initialDurationMs && moodChange == null && momentChange == null) {
                    if (activeMood != null && nextMood.isNotEmpty()) {
                        moodChange = nextMood
                    } else if (activeMoment != null && nextMoment.isNotEmpty()) {
                        momentChange = nextMoment
                    }
                }
                if (moodChange != null || momentChange != null) {
                    repo.update(
                        actorId = INFOSET_USER_ACTOR_ID,
                        actorLabel = authorLabel,
                        mood = moodChange,
                        moment = momentChange,
                        durationMs = durationMs,
                        source = "USER_UI",
                    )
                }
                onDismiss()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                saving = false
            }
        }
    }

    var calendar by rememberSaveable { mutableStateOf(false) }
    var selectedDay by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var month by rememberSaveable { mutableStateOf(YearMonth.now()) }
    val zone = ZoneId.systemDefault()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(60_000)
            now = System.currentTimeMillis()
        }
    }
    val today = stateDate(now, zone)
    val overviewScroll = rememberScrollState()
    val calendarScroll = key(calendar) { rememberScrollState() }
    val dayScroll = key(selectedDay) { rememberScrollState() }
    val scroll = when {
        selectedDay != null -> dayScroll
        calendar -> calendarScroll
        else -> overviewScroll
    }
    fun back() {
        when {
            saving -> Unit
            selectedDay != null -> selectedDay = null
            calendar -> calendar = false
            else -> onDismiss()
        }
    }
    SoftwareAlertDialog(
        containerColor = Infoset.palette.paper,
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Mono(if (calendar) "ARCHIVE   /   记录" else "NOW   /   此刻", micro = true) },
        text = {
            // Outside tap always closes. System Back follows day → calendar → overview.
            BackHandler(enabled = calendar) { back() }
            Column(
                Modifier.heightIn(max = 520.dp).fadingScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!calendar) {
                Mono(assistantLabel, micro = true)
                assistantMood?.let { IText(listOfNotNull(it.emoji, it.value).joinToString(" "), Infoset.type.title) }
                assistantMoment?.let { IText(it.value.orEmpty(), Infoset.type.body) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    IText("我的状态", Infoset.type.section, Modifier.weight(1f))
                    QuietAction("保存", ::save, enabled = !saving)
                }
                CompactStateField(
                    value = mood,
                    onValueChange = { mood = it },
                    placeholder = "Mood · 心情",
                    enabled = !saving,
                )
                CompactStateField(
                    value = moment,
                    onValueChange = { moment = it },
                    placeholder = "Moment · 正在做 / 想什么",
                    enabled = !saving,
                )
                val custom = durationMs != 30L * 60_000L && durationMs != DefaultSharedStateDuration
                val customLabel = when {
                    !custom -> "自填时间"
                    durationMs % DefaultSharedStateDuration == 0L -> "${durationMs / DefaultSharedStateDuration} 小时"
                    else -> "${durationMs / 60_000L} 分钟"
                }
                FlowRow(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    DurationChoice("30 分钟", durationMs == 30L * 60_000L, !saving) { durationMs = 30L * 60_000L }
                    DurationChoice("1 小时", durationMs == DefaultSharedStateDuration, !saving) {
                        durationMs = DefaultSharedStateDuration
                    }
                    DurationChoice(customLabel, custom, !saving) {
                        if (durationMs % (60L * 60_000L) == 0L) {
                            customDurationHours = true
                            customDurationValue = (durationMs / (60L * 60_000L)).coerceAtLeast(1L).toString()
                        } else {
                            customDurationHours = false
                            customDurationValue = (durationMs / 60_000L).coerceAtLeast(1L).toString()
                        }
                        customDurationOpen = true
                    }
                }
                if (failed) IText("状态没有保存，请重试。", Infoset.type.bodySmall)

                androidx.compose.foundation.layout.Box(
                    Modifier.fillMaxWidth().height(1.dp).background(Infoset.palette.line),
                )
                IText("我们的状态历史 · 24 小时", Infoset.type.title)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton({ back() }) { Text("‹ 返回") }
                        IText(selectedDay?.toString() ?: "历史状态", Infoset.type.title)
                    }
                }
                if (calendar && selectedDay == null) {
                    val dates = remember(assistantRows, userRows, zone, now) {
                        (assistantRows.asSequence() + userRows.asSequence())
                            .filter { it.startedAt <= now }
                            .mapTo(hashSetOf()) { stateDate(it.startedAt, zone) }
                    }
                    val weeks = remember(month) { stateWeeks(month) }
                    val fontScale = LocalDensity.current.fontScale
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                        TextButton({ month = month.minusMonths(1) }, Modifier.semantics { contentDescription = "上个月" }) { Text("‹") }
                        IText(month.toString(), Infoset.type.title)
                        TextButton({ month = month.plusMonths(1) }, Modifier.semantics { contentDescription = "下个月" }, enabled = month < YearMonth.from(today)) { Text("›") }
                    }
                    Row { "一二三四五六日".forEach { Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(it.toString()) } } }
                    weeks.forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { date ->
                                val cell = Modifier.weight(1f).height(44.dp)
                                if (date == null) {
                                    Box(cell)
                                } else {
                                    val marked = date in dates
                                    val palette = Infoset.palette
                                    val shape = RoundedCornerShape(12.dp)
                                    Box(cell.padding(1.dp).clip(shape)
                                        .background(if (date == today) palette.accent else palette.accent.copy(alpha = if (marked) .12f else 0f))
                                        .semantics { contentDescription = date.toString() + if (marked) "，有记录" else "，无记录" }
                                        .then(if (marked) Modifier.clickable(role = Role.Button) { selectedDay = date } else Modifier),
                                        contentAlignment = Alignment.Center) {
                                        Text(date.dayOfMonth.toString(), maxLines = 1,
                                            style = if (fontScale > 1.3f) Infoset.type.micro else Infoset.type.label,
                                            color = when {
                                                date == today -> palette.base
                                                marked -> palette.accent
                                                else -> palette.ink3
                                            })
                                        if (marked) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
                                            .width(4.dp).height(4.dp).background(if (date == today) palette.base else palette.accent, RoundedCornerShape(50)))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Row(Modifier.stateDivider(), horizontalArrangement = Arrangement.spacedBy(25.dp)) {
                        listOf("你 · $assistantLabel" to assistantRows, "我 · $authorLabel" to userRows).forEach { (label, rows) ->
                            val recent = remember(rows, now, selectedDay, zone) {
                                rows.filter { stateInRange(it.startedAt, now, selectedDay, zone) }.groupBy { it.startedAt }
                            }
                            Column(Modifier.weight(1f)) {
                                Mono(label, micro = true)
                                if (recent.isEmpty()) IText("暂无历史", Infoset.type.bodySmall)
                                recent.forEach { (_, batch) ->
                                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        batch.forEach { row ->
                                            val label = when (delivery[row.id]) {
                                                "ACKNOWLEDGED", "DELIVERED" -> "已送达 $assistantLabel"
                                                "PENDING" -> if (row.endedAt == null && row.expectedEndAt > now &&
                                                    row.visibleToPartner && row.affectsContext
                                                ) "待送达 $assistantLabel" else "提醒已失效"
                                                "RETRACTED" -> "提醒已失效"
                                                else -> null
                                            }
                                            SharedStateHistoryRow(row, label)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (!calendar) TextButton({ month = YearMonth.from(today); calendar = true }, Modifier.align(Alignment.CenterHorizontally)) { Text("历史状态  ›") }
                }
            }
        }, confirmButton = {},
    )

    if (customDurationOpen) {
        val amount = customDurationValue.toLongOrNull()
        val multiplier = if (customDurationHours) 60L * 60_000L else 60_000L
        val valid = amount != null && amount > 0L && amount <= Long.MAX_VALUE / multiplier
        SoftwareAlertDialog(
            containerColor = Infoset.palette.paper,
            onDismissRequest = { customDurationOpen = false },
            title = { IText("自填时间", Infoset.type.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompactStateField(
                        value = customDurationValue,
                        onValueChange = { customDurationValue = it.filter(Char::isDigit).take(8) },
                        placeholder = "时长",
                        enabled = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        DurationChoice("分钟", !customDurationHours) { customDurationHours = false }
                        DurationChoice("小时", customDurationHours) { customDurationHours = true }
                    }
                }
            },
            confirmButton = {
                QuietAction("确定", {
                    durationMs = requireNotNull(amount) * multiplier
                    customDurationOpen = false
                }, enabled = valid)
            },
            dismissButton = { QuietAction("取消", { customDurationOpen = false }) },
        )
    }
}

@Composable
private fun CompactStateField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    enabled: Boolean,
) {
    val p = Infoset.palette
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = Infoset.type.body.copy(color = if (enabled) p.ink else p.ink3),
        cursorBrush = SolidColor(p.accent),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 42.dp)
            .border(.75.dp, p.line2, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp),
        decorationBox = { field ->
            androidx.compose.foundation.layout.Box {
                if (value.isEmpty()) IText(placeholder, Infoset.type.bodySmall, color = p.ink3)
                field()
            }
        },
    )
}

@Composable
private fun SharedStateSummaryActor(
    label: String,
    aire: Boolean,
    mood: SharedStateEventEntity?,
    moment: SharedStateEventEntity?,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IdentityDot(aire)
            IText(label, Infoset.type.title, maxLines = 1)
        }
        val moodLabel = mood?.let { listOfNotNull(it.emoji, it.value).joinToString(" ").trim() }.orEmpty()
        val summary = if (moodLabel.isNotBlank()) {
            moodLabel + if (moment == null) "" else " …"
        } else if (moment != null) {
            "此刻 …"
        } else if (aire) {
            "查看近况"
        } else {
            "设置我的状态"
        }
        IText(summary, Infoset.type.bodySmall, maxLines = 1)
    }
}

@Composable
private fun DurationChoice(label: String, selected: Boolean, enabled: Boolean = true, choose: () -> Unit) {
    val p = Infoset.palette
    val shape = RoundedCornerShape(50)
    val fill by animateColorAsState(
        p.accent.copy(alpha = if (selected) .16f else 0f),
        if (Infoset.env.reducedMotion) snap() else tween(160),
        label = "Status duration",
    )
    androidx.compose.foundation.layout.Box(
        Modifier.heightIn(min = 48.dp).clip(shape)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = choose).padding(vertical = 6.dp)
            .background(fill, shape)
            .border(1.dp, p.accent.copy(alpha = if (selected) .48f else 0f), shape)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        IText(label, Infoset.type.label, color = if (selected) p.accent else p.ink2)
    }
}
