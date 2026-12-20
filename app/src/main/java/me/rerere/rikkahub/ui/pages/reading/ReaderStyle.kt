package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.db.entity.ReadingPreferenceEntity
import me.rerere.rikkahub.data.repository.ReadingRepository
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.hooks.rememberSharedPreferenceString
import org.koin.compose.koinInject

internal data class LeafInk(val paper: Color, val ink: Color, val panel: Color, val accent: Color) {
    val quiet
        get() = ink.copy(alpha = .66f)
}

@Composable
internal fun readerInk(theme: String): LeafInk {
    val dark =
        theme == "NIGHT" ||
            (theme == "SYSTEM" && MaterialTheme.colorScheme.background.luminance() < .36f)
    return when {
        dark -> LeafInk(Color(0xff292625), Color(0xffe6dccf), Color(0xff393432), Color(0xffd1b697))
        theme == "PAPER" ->
            LeafInk(Color(0xfff3eee5), Color(0xff423a32), Color(0xfffbf7ef), Color(0xff755944))
        else -> LeafInk(Color(0xfff9fbfd), Color(0xff263949), Color(0xfff0f4f7), Color(0xff49697d))
    }
}

// The same Room preference is used by the toolbar and the global settings route.
// Font face and transition have no Room columns. Store only those visual choices locally.
@Stable
internal class ReaderStyle(
    val prefs: ReadingPreferenceEntity,
    val ink: LeafInk,
    val face: MutableState<String?>,
    val turn: MutableState<String?>,
    val meter: MutableState<String?>,
    val update: ((ReadingPreferenceEntity) -> ReadingPreferenceEntity) -> Unit,
) {
    val family
        get() =
            when (face.value) {
                "黑体" -> FontFamily.SansSerif
                "等宽" -> FontFamily.Monospace
                else -> FontFamily.Serif
            }
}

@Composable
internal fun readerStyle(repository: ReadingRepository): ReaderStyle {
    val observed by
        remember(repository) { repository.observePreference() }.collectAsState(initial = null)
    val prefs = observed ?: ReadingPreferenceEntity()
    val scope = rememberCoroutineScope()
    val lock = remember(repository) { Mutex() }
    return ReaderStyle(
        prefs,
        readerInk(prefs.theme),
        rememberSharedPreferenceString("reading.typeface", "宋体"),
        rememberSharedPreferenceString("reading.transition", "仿真"),
        rememberSharedPreferenceString("reading.meter", "页码"),
    ) { transform ->
        scope.launch { lock.withLock { repository.setPreference(transform) } }
    }
}

@Composable
internal fun ReaderEditor(
    style: ReaderStyle,
    modifier: Modifier = Modifier,
    full: (() -> Unit)? = null,
    book: (() -> Unit)? = null,
) {
    val p = style.prefs
    val c = style.ink
    val save = style.update
    val scroll = rememberScrollState()
    var gap by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var font by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var clock by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column(
        modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        if (full != null)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "阅读设置",
                    Modifier.weight(1f),
                    fontWeight = FontWeight.SemiBold,
                    color = c.ink,
                    fontSize = 17.sp,
                )
                LeafAction(LeafGlyph.Expand, "全局阅读设置", c.quiet, action = full)
            }
        if (book != null) TextButton(onClick = book, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text("本书信息与编辑") }
        ReaderSlider("亮度", p.brightness, .25f..1f, c) { v -> save { it.copy(brightness = v) } }
        ReaderRow("字号", c) {
            if (full != null) Pick(style.face.value ?: "宋体", font, c) { font = !font }
            Pick("A−", false, c) { save { it.copy(fontScale = it.fontScale - .05f) } }
            Text((20 * p.fontScale).roundToInt().toString(), fontSize = 14.sp, color = c.ink)
            Pick("A＋", false, c) { save { it.copy(fontScale = it.fontScale + .05f) } }
        }
        if (font || full == null) {
            ReaderRow("字形", c) {
                listOf("宋体", "黑体", "等宽").forEach { name ->
                    Pick(name, style.face.value == name, c) { style.face.value = name }
                }
            }
            ReaderSlider("字号", p.fontScale, .7f..2f, c) { v -> save { it.copy(fontScale = v) } }
        }
        ReaderRow("背景", c) {
            listOf("WHITE" to "纸白", "PAPER" to "暖纸", "NIGHT" to "深色", "SYSTEM" to "系统").forEach {
                (id, title) ->
                Pick(title, p.theme == id, c) { save { it.copy(theme = id) } }
            }
        }
        ReaderRow("翻页", c) {
            listOf("仿真", "平移", "无动画", "滚动").forEach { name ->
                Pick(
                    name,
                    if (p.pageMode == "SCROLL") name == "滚动" else style.turn.value == name,
                    c,
                ) {
                    if (name != "滚动") style.turn.value = name
                    save { it.copy(pageMode = if (name == "滚动") "SCROLL" else "PAGED") }
                }
            }
        }
        if (full != null)
            ReaderRow("间距", c) {
                Pick("行距   ·   段距", gap, c) { gap = !gap }
                LeafAction(
                    if (gap) LeafGlyph.Up else LeafGlyph.Down,
                    if (gap) "收起间距" else "展开间距",
                    c.quiet,
                ) {
                    gap = !gap
                }
            }
        if (gap || full == null) {
            ReaderSlider("行距", p.lineSpacing, 1f..2.4f, c) { v ->
                save { it.copy(lineSpacing = v) }
            }
            ReaderSlider("段距", p.paragraphSpacing, 0f..2.5f, c) { v ->
                save { it.copy(paragraphSpacing = v) }
            }
        }
        ReaderRow("自动翻页", c) {
            if (p.autoPageEnabled)
                Pick("${p.autoPageIntervalMs/1000} 秒", clock, c) { clock = !clock }
            Pick(if (p.autoPageEnabled) "开" else "关", p.autoPageEnabled, c) {
                clock = !p.autoPageEnabled
                save { it.copy(autoPageEnabled = !it.autoPageEnabled) }
            }
        }
        if (p.autoPageEnabled && (clock || full == null))
            ReaderSlider("间隔", p.autoPageIntervalMs / 1000f, 3f..120f, c) { v ->
                save { it.copy(autoPageIntervalMs = v.roundToInt() * 1000L) }
            }
        ReaderRow("进度显示", c) {
            listOf("页码", "百分比", "关").forEach { opt ->
                Pick(opt, if (!p.progressVisible) opt == "关" else opt == style.meter.value, c) {
                    if (opt != "关") style.meter.value = opt
                    save { it.copy(progressVisible = opt != "关") }
                }
            }
        }
    }
}

@Composable
private fun Pick(label: String, selected: Boolean, c: LeafInk, action: () -> Unit) {
    Text(
        label,
        Modifier.clickable(onClick = action)
            .heightIn(min = 44.dp)
            .wrapContentHeight()
            .padding(horizontal = 6.dp),
        fontSize = 14.sp,
        color = if (selected) c.accent else c.quiet,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
    )
}

@Composable
private fun ReaderRow(label: String, c: LeafInk, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = c.ink, fontSize = 14.sp, modifier = Modifier.widthIn(max = 95.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReaderRail(
    value: Float,
    change: (Float) -> Unit,
    modifier: Modifier,
    range: ClosedFloatingPointRange<Float>,
    ink: LeafInk,
    enabled: Boolean = true,
    finish: () -> Unit,
) {
    val pct = ((value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
    val state = remember(range) { SliderState(value, 0, range) }
    state.value = value
    Slider(
        state = state,
        onValueChange = change,
        modifier = modifier,
        enabled = enabled,
        onValueChangeFinished = finish,
        thumb = {
            Box(
                Modifier.size(13.dp).background(if (enabled) ink.accent else ink.quiet, CircleShape)
            )
        },
        track = {
            Box(
                Modifier.fillMaxWidth().height(2.dp).background(ink.quiet.copy(.19f), CircleShape)
            ) {
                Box(
                    Modifier.fillMaxWidth(pct)
                        .fillMaxHeight()
                        .background(ink.accent.copy(.72f), CircleShape)
                )
            }
        },
    )
}

@Composable
private fun ReaderSlider(
    label: String,
    start: Float,
    range: ClosedFloatingPointRange<Float>,
    c: LeafInk,
    commit: (Float) -> Unit,
) {
    var dragging by remember(label, range) { mutableFloatStateOf(start.coerceIn(range)) }
    var touching by remember(label) { mutableStateOf(false) }
    // Ignore a stale preference emission while another drag is still waiting for its write.
    var pending by remember(label) { mutableStateOf<Float?>(null) }
    LaunchedEffect(start, touching, pending) {
        if (touching) return@LaunchedEffect
        if (pending != null && start != pending) kotlinx.coroutines.delay(1200L)
        if (!touching) {
            dragging = start.coerceIn(range)
            pending = null
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(label, fontSize = 14.sp, color = c.ink)
        ReaderRail(dragging, { touching = true; dragging = it }, Modifier.weight(1f), range, c) { pending = dragging; touching = false; commit(dragging) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingSettingsPage(repository: ReadingRepository = koinInject()) {
    val style = readerStyle(repository)
    val all by remember(repository) { repository.observeItems() }.collectAsState(emptyList())
    val removed by remember(repository) { repository.observeRemovedIds(me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID) }.collectAsState(emptySet())
    var manage by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<me.rerere.rikkahub.data.db.entity.ReadingItemEntity?>(null) }
    editing?.let { BookEditor(it, repository) { editing = null } }
    Scaffold(
        modifier = Modifier.testTag("reading.settings"),
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton() },
                title = { Text("阅读设置", color = style.ink.ink) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = style.ink.paper),
            )
        },
        containerColor = style.ink.paper,
    ) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                FilterChip(!manage, { manage = false }, label = { Text("阅读样式") })
                FilterChip(manage, { manage = true }, label = { Text("书籍管理") })
            }
            if (!manage) ReaderEditor(style)
            else androidx.compose.foundation.lazy.LazyColumn {
                val books = all.filterNot { it.readingItemId in removed }
                items(books.size, key = { books[it].readingItemId }) { i ->
                    val item = books[i]
                    ListItem(headlineContent = { Text(item.title) },
                        supportingContent = { Text((item.author ?: "未署名") + " · " + item.sourceKind + " · v" + item.documentVersion) },
                        trailingContent = { TextButton(onClick = { editing = item }) { Text("编辑") } })
                }
            }
        }
    }
}
