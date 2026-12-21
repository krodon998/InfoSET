package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.*
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01
import me.rerere.hugeicons.stroke.Edit01
import me.rerere.hugeicons.stroke.Edit03
import me.rerere.hugeicons.stroke.Search01
import me.rerere.hugeicons.stroke.Settings03
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.JournalStamp
import me.rerere.rikkahub.ui.context.*
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain
import org.koin.compose.koinInject

@Composable
internal fun LifeTabs(labels: List<String>, selected: Int, tag: String, select: (Int) -> Unit) {
    val p = Infoset.palette
    val travel = rememberLensTravel(selected, Infoset.env.reducedMotion || Infoset.env.lowGpu)
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val change: (Int) -> Unit = { i ->
        if (i != selected) {
            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
            select(i)
        }
    }
    GlassTabTrack(
        count = labels.size,
        travel = travel,
        palette = p,
        backdrop = null,
        modifier = Modifier.fillMaxWidth(),
        tag = tag,
        onRelease = change
    ) {
        labels.forEachIndexed { i, label ->
            val focus = travel.finger.floatValue.let { if (it.isFinite()) kotlin.math.round(it).toInt() else selected }
            Box(
                Modifier.weight(1f).clip(CircleShape).selectable(selected == i, role = Role.Tab, onClick = { change(i) })
                    .heightIn(min = 46.dp).padding(horizontal = 3.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    style = Infoset.type.title,
                    color = if (focus == i) p.accent else p.ink2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
    }
}

@Composable
internal fun LifeAction(icon: ImageVector, label: String, click: () -> Unit) {
    IconButton(onClick = click) { Icon(icon, label, Modifier.size(21.dp), tint = Infoset.palette.ink) }
}

private data class DiaryLine(
    val id: String,
    val author: String,
    val day: String,
    val created: Long,
    val body: String,
    val stamp: JournalStamp? = null
)

private fun Modifier.stitch(ink: Color, thread: Color, open: Boolean, left: Boolean) = drawBehind {
    val x = 11.dp.toPx()
    val pitch = 7.dp.toPx()
    val gap = if (open) 3.dp.toPx() else 1.dp.toPx()
    for (side in listOf(-1, 1)) {
        val edge = x + side * gap
        drawLine(ink.copy(.24f), Offset(edge, 0f), Offset(edge, size.height), .8.dp.toPx())
        var y = if (side == 1) pitch * .5f else 0f
        while (y < size.height) {
            drawLine(ink.copy(.32f), Offset(edge, y), Offset(edge + side * 3.dp.toPx(), y), 1.dp.toPx())
            y += pitch
        }
    }
    val c = Offset(x + (if (left) -gap else gap), 20.dp.toPx())
    drawCircle(thread.copy(.14f), 8.dp.toPx(), c)
    drawCircle(thread, 4.dp.toPx(), c)
    drawCircle(Color.White.copy(.9f), 1.5.dp.toPx(), c - Offset(1.dp.toPx(), 1.dp.toPx()))
}

@Composable
internal fun OrbitChip(text: String, active: Boolean = false, click: () -> Unit) {
    val p = Infoset.palette
    val fill by androidx.compose.animation.animateColorAsState(
        if (active) p.accent.copy(.23f) else p.sheet.copy(.55f),
        animationSpec = androidx.compose.animation.core.tween(if (Infoset.env.reducedMotion) 0 else 190),
        label = "月轨"
    )
    Box(
        Modifier.heightIn(min = 42.dp).hairlineGlass(CircleShape, p, elevation = 2.dp)
            .clip(CircleShape).background(fill).clickable(onClick = click).padding(horizontal = 14.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = Infoset.type.title, color = if (active) p.accent else p.ink)
    }
}

@Composable
internal fun DayCanvas(title: String, subtitle: String, action: @Composable () -> Unit, body: @Composable ColumnScope.() -> Unit) {
    val p = Infoset.palette
    val nav = LocalNavController.current
    Column(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(p.accent.copy(.12f), p.base, p.base)))
            .safeDrawingPadding().imePadding().padding(horizontal = 18.dp).padding(bottom = LocalSoftwareDockInset.current)
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundBack({ nav.popBackStack() }, "返回")
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = Infoset.type.section)
                Text(subtitle, style = Infoset.type.label)
            }
            action()
        }
        body()
    }
}

@Composable
internal fun DiaryPage(db: AppDatabase = koinInject()) = SoftwareVisualHost {
    val p = Infoset.palette
    val actorKey = LocalSettings.current.assistantId
    val actor = actorKey.toString()
    val privateIndex = journalIndex(actorKey)
    var privateOpen by remember(actor) { mutableStateOf(false) }
    var privateId by remember(actor) { mutableStateOf<java.util.UUID?>(null) }
    if (privateOpen) {
        PrivatePages(actorKey, privateId) {
            privateOpen = false
            privateId = null
        }
    }
    var searching by rememberSaveable { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { context.getSharedPreferences("ordinary-diary", android.content.Context.MODE_PRIVATE) }
    var dense by remember { mutableStateOf(prefs.getBoolean("dense", false)) }
    var menu by remember { mutableStateOf(false) }
    val nav = LocalNavController.current
    val user = INFOSET_USER_ACTOR_ID
    val dao = db.lifeDao()
    val segments by remember(actor) { dao.journal(listOf(user, actor)) }.collectAsState(initial = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableIntStateOf(0) }
    var edit by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val today by produceState(LocalDate.now().toString()) {
        while (true) {
            value = LocalDate.now().toString()
            kotlinx.coroutines.delay(30000)
        }
    }
    val shown = remember(segments, privateIndex, query, author, actor) {
        val word = query.trim()
        val ordinary = segments.map { DiaryLine(it.id, it.author, it.day, it.created, it.body) }
        val privatePages = privateIndex.rows.map { stamp ->
            DiaryLine("private/${stamp.id}", actor, stamp.day, stamp.created, stamp.title.ifBlank { stamp.label }, stamp)
        }
        (ordinary + privatePages).filter {
            (author == 0 || (it.author == user) == (author == 1)) &&
                (it.day.contains(word) || it.body.contains(word, true) || it.stamp?.tag?.contains(word, true) == true)
        }
            .sortedWith(compareByDescending<DiaryLine> { it.day }.thenBy { it.created })
    }
    val list = rememberLazyListState()
    LaunchedEffect(query, author) { list.scrollToItem(0) }
    val hits = remember(shown, query) {
        val word = query.trim()
        buildList<Pair<Int, Int>> {
            if (word.isNotEmpty()) {
                shown.forEachIndexed { i, row ->
                    var at = row.body.indexOf(word, ignoreCase = true)
                    if (at < 0) add(i to -1)
                    while (at >= 0) {
                        add(i to at)
                        at = row.body.indexOf(word, at + word.length, true)
                    }
                }
            }
        }
    }
    var cursor by remember(hits) { mutableIntStateOf(0) }
    val hit = hits.getOrNull(cursor)
    LaunchedEffect(hit, shown) { if (hit != null) list.scrollToItem(hit.first) }
    if (menu) {
        SoftwareAlertDialog(
            onDismissRequest = { menu = false },
            title = { Text("日记设置") },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("紧凑排版", Modifier.weight(1f))
                        Switch(dense, {
                            dense = it
                            prefs.edit().putBoolean("dense", it).apply()
                        })
                    }
                    TextButton(onClick = {
                        menu = false
                        nav.navigate(me.rerere.rikkahub.Screen.Backup)
                    }) { Text("数据管理与单独备份") }
                }
            },
            confirmButton = { TextButton(onClick = { menu = false }) { Text("完成") } }
        )
    }
    DayCanvas("日记", today, {
        LifeAction(HugeIcons.Search01, "搜索日记") {
            searching = !searching
            query = ""
        }
        LifeAction(HugeIcons.Settings03, "日记设置") { menu = true }
    }) {
        LifeTabs(listOf("合页", "我的日记", "Aire 的日记"), author, "diary.tabs") { author = it }
        androidx.compose.animation.AnimatedVisibility(searching) {
            OutlinedTextField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(top = 10.dp),
                singleLine = true,
                placeholder = { Text("文字、日期或私库原编号") },
                shape = CircleShape
            )
        }
        if (hit != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { cursor = (cursor + hits.size - 1) % hits.size }) { Text("上一处") }
                Text("${cursor + 1} / ${hits.size}", style = Infoset.type.label)
                TextButton(onClick = { cursor = (cursor + 1) % hits.size }) { Text("下一处") }
            }
        }
        if (author != 1) {
            val counts = remember(privateIndex) { privateIndex.rows.filter { it.imported }.groupingBy { it.kind }.eachCount() }
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                    privateId = null
                    privateOpen = true
                }
                    .padding(vertical = 11.dp, horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LunarDate(LocalDate.parse(today))
                Column(Modifier.weight(1f).padding(horizontal = 7.dp)) {
                    Text("私密库   ·   已迁入 ${counts.values.sum()} 条", style = Infoset.type.title)
                    Text(privateIndex.issue ?: "日记 ${counts["JRN"] ?: 0}    交接 ${counts["HOF"] ?: 0}    意图 ${counts["INT"] ?: 0}", style = Infoset.type.label)
                }
                Text("逐条核对", style = Infoset.type.label, color = p.accent)
                Icon(HugeIcons.ArrowRight01, null, Modifier.size(16.dp), tint = p.accent)
            }
        } else {
            Spacer(Modifier.height(12.dp))
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(state = list, contentPadding = PaddingValues(bottom = 92.dp)) {
                if (shown.isEmpty()) {
                    item {
                        Text(
                            if (query.isBlank()) "今天的纸页还是空的" else "没有找到这一页",
                            Modifier.padding(24.dp),
                            style = Infoset.type.bodySmall
                        )
                    }
                }
                itemsIndexed(shown, key = { _, row -> row.id }) { i, row ->
                    val first = shown.getOrNull(i - 1)?.day != row.day
                    val mine = row.author == user
                    val ink = if (mine) p.accent else p.gold
                    val stamp = row.stamp
                    val still = Infoset.env.reducedMotion || Infoset.env.lowGpu
                    Column(if (still) Modifier else Modifier.animateItem()) {
                        if (first) {
                            val d = LocalDate.parse(row.day)
                            Row(Modifier.fillMaxWidth().padding(top = 13.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text("%02d".format(d.dayOfMonth), style = Infoset.type.section)
                                Text(
                                    "${d.year} 年 ${d.monthValue} 月   周${"一二三四五六日"[d.dayOfWeek.value - 1]}",
                                    Modifier.padding(horizontal = 10.dp),
                                    style = Infoset.type.label
                                )
                                HorizontalDivider(Modifier.weight(1f), color = p.line)
                                if (row.day == today) Text("  今天", style = Infoset.type.label, color = p.accent)
                            }
                        }
                        Row(Modifier.fillMaxWidth().stitch(p.ink3, ink, row.day == today, mine).padding(start = 30.dp, bottom = 8.dp)) {
                            if (stamp != null) {
                                val shape = RoundedCornerShape(6.dp, 20.dp, 20.dp, 20.dp)
                                Column(
                                    Modifier.fillMaxWidth().clip(shape)
                                        .background(Brush.linearGradient(listOf(Color(0xff182b4b), Color(0xff0b1326))))
                                        .paperGrain(.045f, true).clickable {
                                            privateId = stamp.id
                                            privateOpen = true
                                        }
                                        .padding(horizontal = 16.dp, vertical = 13.dp)
                                ) {
                                    Text(
                                        listOfNotNull("Aire", row.created.clockLabel(), "私密" + stamp.label, stamp.position?.let { "#$it" })
                                            .joinToString("  ·  "),
                                        style = Infoset.type.label,
                                        color = Color(0xffc0d6ff)
                                    )
                                    Text(
                                        stamp.title.ifBlank { stamp.tag },
                                        Modifier.padding(top = 7.dp),
                                        style = Infoset.type.body,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                            } else {
                                Column(Modifier.weight(1f).paperGrain(if (row.day == today) .02f else .045f, p.night).padding(end = 6.dp, bottom = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                                        Text((if (mine) "我" else "Aire") + "   ·   " + row.created.clockLabel(), Modifier.weight(1f), style = Infoset.type.label)
                                        if (row.day == today && mine) {
                                            LifeAction(HugeIcons.Edit01, "编辑这一段") {
                                                edit = row.id
                                                draft = row.body
                                                failed = false
                                            }
                                        }
                                    }
                                    val word = query.trim()
                                    var layout by remember(row.body, dense) { mutableStateOf<TextLayoutResult?>(null) }
                                    LaunchedEffect(hit, layout) {
                                        if (hit != null && hit.first == i && hit.second >= 0) {
                                            val y = layout?.getBoundingBox(hit.second)?.top ?: return@LaunchedEffect
                                            list.scrollToItem(i, y.toInt())
                                        }
                                    }
                                    androidx.compose.foundation.text.selection.SelectionContainer {
                                        Text(
                                            buildAnnotatedString {
                                                append(row.body)
                                                if (word.isNotEmpty()) {
                                                    var at = row.body.indexOf(word, ignoreCase = true)
                                                    while (at >= 0) {
                                                        addStyle(SpanStyle(background = p.accent.copy(if (hit?.first == i && hit.second == at) .46f else .16f)), at, at + word.length)
                                                        at = row.body.indexOf(word, at + word.length, true)
                                                    }
                                                }
                                            },
                                            style = if (dense) Infoset.type.body else Infoset.type.bodyLong,
                                            onTextLayout = { layout = it }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp)
                    .hairlineGlass(CircleShape, p, tint = .82f, elevation = 8.dp).clip(CircleShape)
                    .clickable {
                        draft = ""
                        edit = ""
                        failed = false
                    }.padding(horizontal = 20.dp, vertical = 13.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(HugeIcons.Edit03, null, Modifier.size(18.dp), tint = p.accent)
                    Text("写今天", style = Infoset.type.title, color = p.accent)
                }
            }
        }
    }
    edit?.let { id ->
        SoftwareAlertDialog(
            onDismissRequest = { if (!busy) edit = null },
            title = { Text(if (id.isEmpty()) "续写今天" else "修改这一段") },
            text = {
                Column {
                    OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth(), minLines = 5, maxLines = 12)
                    if (failed) Text("保存失败，请检查日期和字数")
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && draft.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            dao.writeToday(user, draft, id.takeIf { it.isNotEmpty() })
                            draft = ""
                            edit = null
                            query = ""
                            author = 0
                            list.scrollToItem(0)
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("写入") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { edit = null }) { Text("取消") } }
        )
    }
}
