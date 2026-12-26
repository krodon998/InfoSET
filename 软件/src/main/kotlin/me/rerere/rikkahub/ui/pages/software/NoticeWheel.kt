package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.*
import kotlin.math.abs
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.repository.AgendaNotice
import me.rerere.rikkahub.data.repository.localNotice
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass

private fun LazyListState.centerItem(): Int {
    val info = layoutInfo
    val middle = (info.viewportEndOffset + info.viewportStartOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - middle) }?.index ?: firstVisibleItemIndex
}

@Composable
private fun Wheel(state: LazyListState, count: Int, name: String, modifier: Modifier, label: (Int) -> String) {
    val p = Infoset.palette
    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val center by remember(state) { derivedStateOf { state.centerItem() } }
    val scope = rememberCoroutineScope()
    val row = 44.dp
    LazyColumn(modifier.height(row * 5).semantics {
        contentDescription = name
        stateDescription = label(center)
    }, state = state, contentPadding = PaddingValues(vertical = row * 2),
        flingBehavior = rememberSnapFlingBehavior(lazyListState = state)) {
        items(count) { i ->
            val distance = abs(i - center)
            Box(Modifier.fillMaxWidth().height(row).clickable {
                scope.launch { if (still) state.scrollToItem(i) else state.animateScrollToItem(i) }
            }.graphicsLayer {
                val info = state.layoutInfo
                val cell = info.visibleItemsInfo.firstOrNull { it.index == i }
                val delta = if (cell != null) (cell.offset + cell.size * .5f -
                    (info.viewportEndOffset + info.viewportStartOffset) * .5f) / cell.size.coerceAtLeast(1) else 0f
                alpha = (1f - abs(delta) * .43f).coerceIn(.08f, 1f)
                if (!still) {
                    rotationX = delta * -18f
                    scaleX = 1f - .053f * abs(delta)
                    cameraDistance = 14f * density
                }
            }, contentAlignment = Alignment.Center) {
                Text(label(i), fontSize = if (name == "日期") 15.sp else 18.sp, maxLines = 1,
                    fontWeight = if (distance == 0) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (distance == 0) p.ink else p.ink2)
            }
        }
    }
}

@Composable
internal fun NoticeWheel(
    old: AgendaNotice?, suggestion: LocalDateTime, zone: ZoneId, busy: Boolean, failed: Boolean,
    cancel: () -> Unit, save: (AgendaNotice?) -> Unit
) {
    val p = Infoset.palette
    val today = remember { LocalDate.now(zone) }
    val initial = remember {
        val next = LocalDateTime.now(zone).plusMinutes(5).withSecond(0).withNano(0)
        val existing = old?.let {
            val instant = if (it.days > 0 && it.at <= System.currentTimeMillis())
                me.rerere.rikkahub.data.repository.nextDue(it.at, zone.id, it.days, System.currentTimeMillis())
            else it.at
            Instant.ofEpochMilli(instant).atZone(zone).toLocalDateTime()
        }
        existing ?: maxOf(next, suggestion)
    }
    val date = rememberLazyListState(36500)
    val hour = rememberLazyListState(24 * 400 + initial.hour)
    val minute = rememberLazyListState(60 * 400 + initial.minute)
    val moving = date.isScrollInProgress || hour.isScrollInProgress || minute.isScrollInProgress
    var repeat by remember { mutableIntStateOf(old?.days ?: 0) }
    var alarm by remember { mutableStateOf(old?.alarm ?: false) }
    var choices by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf("") }
    fun day(i: Int) = initial.toLocalDate().plusDays(i.toLong() - 36500)
    fun repeatTitle(n: Int) = when (n) { 0 -> "仅一次"; 1 -> "每天"; 7 -> "每周"; else -> "每 " + n + " 天" }
    Dialog(onDismissRequest = { if (!busy) cancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(31.dp)
        Column(Modifier.safeDrawingPadding().padding(12.dp).widthIn(max = 420.dp).fillMaxWidth()
            .hairlineGlass(shape, p, tint = .94f, elevation = 12.dp).clip(shape).background(p.base.copy(.97f))
            .verticalScroll(rememberScrollState()).padding(14.dp).testTag("agenda.notice")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = !busy, onClick = cancel) { Text("取消") }
                Text("设置提醒", style = Infoset.type.title, color = p.ink)
                TextButton(enabled = !busy && !moving, onClick = {
                    val selected = day(date.centerItem()).atTime(hour.centerItem() % 24, minute.centerItem() % 60)
                    val next = runCatching { localNotice(selected, zone, repeat, alarm) }.getOrNull()
                    when {
                        next == null -> issue = "这个时区里没有这个时刻"
                        next.at <= System.currentTimeMillis() -> issue = "选一个还没到的时间"
                        else -> { issue = ""; save(next) }
                    }
                }) { Text("完成") }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(44.dp).background(p.accent.copy(.085f), CircleShape))
                Row(Modifier.fillMaxWidth()) {
                    Wheel(date, 73001, "日期", Modifier.weight(1.9f)) { i ->
                        val d = day(i)
                        (when (d) {
                            today -> "今天"
                            today.plusDays(1) -> "明天"
                            else -> d.monthValue.toString() + "月" + d.dayOfMonth + "日"
                        }) + "周" + "一二三四五六日"[d.dayOfWeek.value - 1]
                    }
                    Wheel(hour, 24 * 800, "时", Modifier.weight(1f)) { (it % 24).toString().padStart(2, '0') + " 时" }
                    Wheel(minute, 60 * 800, "分", Modifier.weight(1f)) { (it % 60).toString().padStart(2, '0') + " 分" }
                }
            }
            Text(day(date.centerItem()).year.toString() + " 年 · " + zone.id, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                style = Infoset.type.label, color = p.ink2)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(21.dp)).background(p.sheet.copy(.78f))) {
                Row(Modifier.fillMaxWidth().clickable { choices = !choices }.padding(15.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("重复", Modifier.weight(1f), style = Infoset.type.title)
                    Text(repeatTitle(repeat) + if (choices) "  ⌃" else "  ›", color = p.ink2, style = Infoset.type.body)
                }
                AnimatedVisibility(choices) {
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)) {
                        listOfNotNull(0, 1, 7, old?.days).distinct().forEach { n ->
                            OrbitChip(repeatTitle(n), n == repeat) { repeat = n; choices = false }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = p.lineFaint)
                FlowRow(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("提醒方式", Modifier.padding(vertical = 13.dp), style = Infoset.type.body)
                    for (bell in listOf(false, true)) {
                        Row(Modifier.heightIn(min = 46.dp).clip(CircleShape).clickable { alarm = bell },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(alarm == bell, null, Modifier.padding(5.dp))
                            Text(if (bell) "闹钟提醒" else "通知提醒", style = Infoset.type.bodySmall)
                        }
                    }
                }
            }
            if (alarm) Text("使用手机的闹钟音量与日程闹钟通知通道", Modifier.padding(10.dp), style = Infoset.type.label)
            if (failed || issue.isNotEmpty()) Text(if (failed) "保存失败，请再试一次" else issue, Modifier.padding(8.dp), color = p.accent)
            if (old != null) TextButton(onClick = { save(null) }, enabled = !busy,
                modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("关闭提醒") }
        }
    }
}

/** Same wheel interaction as reminders; scheduling a post must not silently turn
 * an invalid local clock time into a different hour at a daylight-saving gap. */
internal fun futureMomentSchedule(
    local: LocalDateTime, zone: ZoneId, now: Long, reference: Long?
): Long? {
    val offsets = zone.rules.getValidOffsets(local)
    if (offsets.isEmpty()) return null
    val priorOffset = reference?.let { Instant.ofEpochMilli(it).atZone(zone).offset }
    val offset = priorOffset?.takeIf { it in offsets } ?: offsets.first()
    return local.toInstant(offset).toEpochMilli().takeIf { it > now }
}

@Composable
internal fun MomentSchedulePicker(
    initial: Long?,
    cancel: () -> Unit,
    save: (Long) -> Unit,
) {
    val p = Infoset.palette
    val zone = remember { ZoneId.systemDefault() }
    val today = remember { LocalDate.now(zone) }
    val seed = remember {
        val now = System.currentTimeMillis()
        Instant.ofEpochMilli(initial?.takeIf { it > now } ?: (now + 60L * 60_000L))
            .atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
    }
    val date = rememberLazyListState(36500)
    val hour = rememberLazyListState(24 * 400 + seed.hour)
    val minute = rememberLazyListState(60 * 400 + seed.minute)
    var issue by remember { mutableStateOf("") }
    val moving = date.isScrollInProgress || hour.isScrollInProgress || minute.isScrollInProgress
    fun day(index: Int): LocalDate = seed.toLocalDate().plusDays(index.toLong() - 36500)
    Dialog(onDismissRequest = cancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(31.dp)
        Column(Modifier.safeDrawingPadding().padding(12.dp).widthIn(max = 420.dp)
            .fillMaxWidth().hairlineGlass(shape, p, tint = .94f, elevation = 12.dp)
            .clip(shape).background(p.base.copy(.97f)).verticalScroll(rememberScrollState())
            .padding(14.dp).testTag("moment.schedule.wheel")) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = cancel) { Text("取消") }
                Text("发布时间", style = Infoset.type.title, color = p.ink)
                TextButton(enabled = !moving, onClick = {
                    val selected = day(date.centerItem()).atTime(hour.centerItem() % 24, minute.centerItem() % 60)
                    val next = futureMomentSchedule(selected, zone, System.currentTimeMillis(), initial)
                    if (next == null) {
                        issue = if (zone.rules.getValidOffsets(selected).isEmpty())
                            "这个时区里没有这个时刻" else "选一个还没到的时间"
                    } else save(next)
                }) { Text("完成") }
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().height(44.dp).background(p.accent.copy(.085f), CircleShape))
                Row(Modifier.fillMaxWidth()) {
                    Wheel(date, 73001, "日期", Modifier.weight(1.9f)) { index ->
                        val d = day(index)
                        val label = when (d) {
                            today -> "今天"
                            today.plusDays(1) -> "明天"
                            else -> "${d.monthValue}月${d.dayOfMonth}日"
                        }
                        label + "周" + "一二三四五六日"[d.dayOfWeek.value - 1]
                    }
                    Wheel(hour, 24 * 800, "时", Modifier.weight(1f)) { (it % 24).toString().padStart(2, '0') + " 时" }
                    Wheel(minute, 60 * 800, "分", Modifier.weight(1f)) { (it % 60).toString().padStart(2, '0') + " 分" }
                }
            }
            Text("${day(date.centerItem()).year} 年 · ${zone.id}",
                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                style = Infoset.type.label, color = p.ink2)
            if (issue.isNotEmpty()) Text(issue, Modifier.padding(8.dp), color = p.accent)
        }
    }
}
