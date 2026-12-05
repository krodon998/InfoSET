package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clipToBounds
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import org.koin.compose.koinInject
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.context.LocalSettings

internal enum class SetAxis(val label: String) {
    HOME("此间"), CHAT("叙说"), MEMORY("记忆之宇"), CORE("栖所"), ARMILLARY("万象")
}

internal enum class SetAxisMotion { NONE, RESELECT, SWITCH }

internal fun setAxisMotion(from: SetAxis, to: SetAxis, reducedMotion: Boolean): SetAxisMotion = when {
    reducedMotion -> SetAxisMotion.NONE
    from == to -> SetAxisMotion.RESELECT
    else -> SetAxisMotion.SWITCH
}

@Composable
internal fun SetAxisFrame(selected: SetAxis, primary: Boolean, select: (SetAxis) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 980.dp
        val bottomRail = primary && !wide
        val chatRail = bottomRail && selected == SetAxis.CHAT
        val primaryFraction by animateFloatAsState(
            if (primary) 1f else 0f,
            if (systemReducedMotion()) snap() else tween(InfosetMotion.SHORT,
                delayMillis = if (primary) 0 else InfosetMotion.SHORT / 2, easing = InfosetMotion.Std),
            label = "SET navigation chrome",
        )
        val density = LocalDensity.current
        val railHeight = 68.dp + with(density) { WindowInsets.navigationBars.getBottom(this).toDp() }
        val railClick: (SetAxis) -> Unit = { if (primary) select(it) }
        Row(Modifier.fillMaxSize()) {
            if (wide && primaryFraction > 0f) {
                Box(Modifier.width(128.dp * primaryFraction).clipToBounds()) {
                    SoftwareVisualHost { AxisRail(selected, railClick, wide = true) }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val inset = if (!wide && primaryFraction > 0f) {
                    val rail = WindowInsets(bottom = railHeight * primaryFraction)
                    Modifier.windowInsetsPadding(if (chatRail) WindowInsets.ime.union(rail) else rail)
                } else Modifier
                // Keep the same NavDisplay and rail across tab changes so both can animate.
                Box(Modifier.fillMaxSize().then(inset)) { content() }
                // The keyboard covers the bottom of this edge-to-edge frame. Keep the rail
                // underneath it so each uncovered pixel is already painted during IME dismissal.
                if (!wide && primaryFraction > 0f) {
                    Box(Modifier.align(Alignment.BottomCenter).graphicsLayer {
                        translationY = size.height * (1f - primaryFraction)
                        alpha = primaryFraction
                    }) { SoftwareVisualHost { AxisRail(selected, railClick, wide = false) } }
                }
            }
        }
    }
}

@Composable
private fun AxisRail(selected: SetAxis, select: (SetAxis) -> Unit, wide: Boolean) {
    val palette = Infoset.palette
    val reducedMotion = Infoset.env.reducedMotion
    val scope = rememberCoroutineScope()
    val selectionPulse = remember { Animatable(1f) }
    fun selectWithMotion(tab: SetAxis) {
        if (setAxisMotion(selected, tab, reducedMotion) == SetAxisMotion.RESELECT) {
            scope.launch {
                selectionPulse.snapTo(1f)
                selectionPulse.animateTo(1.45f, tween(120))
                selectionPulse.animateTo(1f, spring(dampingRatio = .68f, stiffness = 260f))
            }
        }
        select(tab)
    }
    val at by animateFloatAsState(selected.ordinal.toFloat(),
        if (reducedMotion) snap() else spring(dampingRatio = .75f, stiffness = 120f),
        label = "SET navigation axis")
    val frame = if (wide) Modifier.testTag("software.axis.rail").width(128.dp).fillMaxHeight().statusBarsPadding()
        else Modifier.fillMaxWidth().navigationBarsPadding()
    BoxWithConstraints(frame.background(Brush.verticalGradient(listOf(
        palette.base, palette.sheet.copy(alpha = .35f)
    )))) {
        val step = if (wide) minOf(76.dp, maxHeight / SetAxis.entries.size) else 68.dp
        val top = if (wide) minOf(92.dp, (maxHeight - step * SetAxis.entries.size).coerceAtLeast(0.dp)) else 0.dp
        val rail = Modifier.drawWithContent {
            drawContent()
            val center = if (wide) Offset(28.dp.toPx(), top.toPx() + (at + .5f) * step.toPx())
                else Offset((at + .5f) * size.width / SetAxis.entries.size, 1.dp.toPx())
            if (wide) {
                drawLine(palette.line, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx())
                for (tab in SetAxis.entries) {
                    val y = top.toPx() + (tab.ordinal + .5f) * step.toPx()
                    drawLine(palette.line2, Offset(center.x, y), Offset(center.x + 10.dp.toPx(), y))
                }
            } else drawLine(palette.line, Offset(0f, center.y), Offset(size.width, center.y), 1.dp.toPx())
            val halo = 14.dp.toPx() * selectionPulse.value
            drawCircle(Brush.radialGradient(listOf(palette.accent.copy(alpha = .35f),
                palette.accent.copy(alpha = 0f)), center, halo), halo, center)
            drawCircle(palette.accent.copy(alpha = .10f), 8.5.dp.toPx(), center)
            drawCircle(palette.base, 4.5.dp.toPx(), center)
            drawCircle(palette.accent, 4.5.dp.toPx(), center, style = Stroke(1.dp.toPx()))
            drawCircle(palette.accent, 2.dp.toPx(), center)
        }.selectableGroup()
        if (wide) Column(rail.fillMaxSize().padding(top = top)) {
            SetAxis.entries.forEach { AxisItem(it, selected, ::selectWithMotion, Modifier.fillMaxWidth().height(step), true) }
        } else Row(rail.fillMaxWidth()) {
            SetAxis.entries.forEach { AxisItem(it, selected, ::selectWithMotion, Modifier.weight(1f).height(step), false) }
        }
    }
}

@Composable
private fun AxisItem(tab: SetAxis, selected: SetAxis, select: (SetAxis) -> Unit, modifier: Modifier, wide: Boolean) {
    val current = tab == selected
    Column(modifier.testTag("software.axis." + tab.name.lowercase())
        .selectable(current, role = Role.Tab) { select(tab) }.padding(start = if (wide) 46.dp else 0.dp),
        horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        IText(tab.label, Infoset.type.bodySmall, color = if (current) Infoset.palette.ink else Infoset.palette.ink2)
        val caption = when (tab) {
            SetAxis.HOME -> "首页"
            SetAxis.CHAT -> "聊天"
            SetAxis.MEMORY -> "记忆"
            SetAxis.CORE -> "AIRE"
            SetAxis.ARMILLARY -> "全部"
        }
        IText(caption, Infoset.type.micro, color = Infoset.palette.ink2)
    }
}

@Composable
internal fun SetDirectoryPage(tab: SetAxis, open: (Screen) -> Unit, switch: (SetAxis) -> Unit) {
    SoftwareVisualHost {
        val palette = Infoset.palette
        val ground = if (tab == SetAxis.ARMILLARY) Modifier.drawWithCache {
            val wash = Brush.linearGradient(listOf(palette.paper, palette.base, palette.sheet))
            val light = Brush.radialGradient(
                listOf(palette.accent.copy(alpha = .09f), Color.Transparent),
                center = Offset(size.width * .78f, size.height * .42f),
                radius = size.minDimension.coerceAtLeast(1f) * .76f,
            )
            val grid = 28.dp.toPx()
            onDrawBehind {
                drawRect(wash)
                drawRect(light)
                var x = grid / 2
                while (x < size.width) {
                    var y = grid / 2
                    while (y < size.height) {
                        drawCircle(palette.steel.copy(alpha = .18f), .65.dp.toPx(), Offset(x, y))
                        y += grid
                    }
                    x += grid
                }
            }
        } else Modifier.background(palette.base)
        Column(Modifier.fillMaxSize().then(ground).statusBarsPadding()
            .then(if (tab == SetAxis.CORE) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tab == SetAxis.CORE) {
                IText(tab.label, Infoset.type.heading)
                IText("设置与模型", Infoset.type.section)
                DirectoryAction("软件设置") { open(Screen.Setting) }
                DirectoryAction("助手与角色") { open(Screen.Assistant) }
                DirectoryAction("模型") { open(Screen.SettingModels) }
                DirectoryAction("Provider") { open(Screen.SettingProvider) }
                DirectoryAction("搜索服务") { open(Screen.SettingSearch) }
                DirectoryAction("通知") { open(Screen.SettingPreferencesNotification) }
                DirectoryAction("备份与恢复") { open(Screen.Backup) }

                IText("运行与恢复", Infoset.type.section)
                DirectoryAction("自主活动") { open(Screen.AutonomousActivity) }
                DirectoryAction("恢复与排程") { open(Screen.RecoveryScheduler) }
                DirectoryAction("请求日志") { open(Screen.Log) }

                val home = koinInject<DaddyHomeRepository>()
                val records by remember(home) { home.observeGrants() }.collectAsStateWithLifecycle(initialValue = null)
                IText("权限与运行记录", Infoset.type.section)
                IText(records?.let { if (it.isEmpty()) "暂无授权记录" else "授权记录 · ${it.size}" } ?: "读取中…", Infoset.type.bodySmall)
                DirectoryAction("查看能力与授权") { open(Screen.DaddyHome) }
                DirectoryAction("去栖所看活动记录") { switch(SetAxis.CORE) }
                val operations = koinInject<CrossAppOperationRepository>()
                val pending by remember(operations) { operations.observeWaitingForHumanCount() }
                    .collectAsStateWithLifecycle(initialValue = null)
                IText("任务审阅", Infoset.type.section)
                IText(pending?.let { if (it == 0) "暂无待确认操作" else "待本人确认 · $it" } ?: "读取中…", Infoset.type.bodySmall)
                DirectoryAction("查看跨应用操作") { open(Screen.CrossAppOperations) }
            } else {
                val expanded = LocalSettings.current.infoOsSettings.armillaryExpanded
                val store = koinInject<SettingsStore>()
                val writes = koinInject<AppScope>()
                var query by rememberSaveable { mutableStateOf("") }
                var searching by rememberSaveable { mutableStateOf(false) }
                fun closeSearch() {
                    searching = false
                    query = ""
                }
                BackHandler(enabled = searching) { closeSearch() }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IText(tab.label, Infoset.type.heading)
                    IText(
                        "Cosmos",
                        Infoset.type.script.copy(fontSize = Infoset.type.script.fontSize * .82f),
                        Modifier.padding(start = 10.dp),
                        color = Infoset.palette.accent,
                    )
                    Spacer(Modifier.weight(1f))
                    androidx.compose.material3.IconButton(
                        onClick = { if (searching) closeSearch() else searching = true },
                        modifier = Modifier.testTag("software.armillary.searchToggle").semantics {
                            contentDescription = if (searching) "收起搜索" else "搜索万象"
                        },
                    ) { GlyphIcon(if (searching) Glyph.Back else Glyph.Search, Infoset.palette.ink, size = 22.dp) }
                }
                if (searching) {
                    val focus = remember { FocusRequester() }
                    androidx.compose.material3.OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        placeholder = { IText("搜索功能入口", Infoset.type.bodySmall) },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("software.armillary.search"),
                    )
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    val projection = rememberArmillaryProjection()
                    val destinations = armillaryDestinations(open, switch, ::closeSearch)
                    val matches = destinations.filter { query.isBlank() || it.matches(query) }
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                        if (matches.isEmpty()) IText("没有匹配的功能入口。", Infoset.type.bodySmall)
                        matches.forEach { destination ->
                            DirectoryAction(
                                destination.name + projection.statusFor(destination.key)?.let { " · " + it }.orEmpty(),
                                { closeSearch(); destination.activate() },
                            )
                        }
                    }
                } else Box(Modifier.weight(1f).fillMaxWidth()) {
                    ArmillaryInstrument(expanded, { next ->
                        writes.launch {
                            store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(armillaryExpanded = next)) }
                        }
                    }, open, switch)
                }
            }
        }
    }
}

private data class OrbitNode(
    val name: String,
    val ring: Int,
    val bearing: Int,
    val activate: () -> Unit,
)

private data class ArmillaryProjection(
    val chat: String? = null,
    val memory: String? = null,
    val runtime: String? = null,
    val home: String? = null,
    val moment: String? = null,
    val mailbox: String? = null,
    val habitat: String? = null,
    val core: String? = null,
) {
    fun statusFor(key: String): String? = when (key) {
        "chat" -> chat
        "memory" -> memory
        "runtime" -> runtime
        "home" -> home
        "moment" -> moment
        "mailbox" -> mailbox
        "habitat" -> habitat
        "core" -> core
        "armillary" -> "当前"
        else -> null
    }
}

@Composable
private fun rememberArmillaryProjection(): ArmillaryProjection {
    val settings = LocalSettings.current
    val home = rememberHomeProjection()
    val posts = koinInject<DynamicPostRepository>()
    val published by remember(posts) { posts.observePublishedRows(limit = 20) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val memory = koinInject<AtomicMemoryRepository>()
    val memoryId = settings.assistantId.toString()
    val atoms by remember(memory, memoryId) { memory.observeAtoms(memoryId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val recalls by remember(memory, memoryId) { memory.observeRecentTraces(memoryId) }
        .collectAsStateWithLifecycle(initialValue = emptyList())

    val recentChat = home.conversations.maxByOrNull { it.updateAt }
    val recentPost = published.maxByOrNull { it.post.publishedAt ?: it.post.createdAt }
    val latestActivity = home.activities.maxByOrNull { it.startedAt }
    val activeTasks = home.runtime.tasks.filterNot {
        it.status in setOf(
            RuntimeExecutionStatus.COMPLETED,
            RuntimeExecutionStatus.FAILED,
            RuntimeExecutionStatus.CANCELLED,
        )
    }
    val currentAttemptIds = activeTasks.mapNotNull { it.currentAttemptId }.toSet()
    val currentModel = home.runtime.attempts
        .filter { it.id in currentAttemptIds }
        .maxByOrNull { it.startedAt }
        ?.modelName

    return ArmillaryProjection(
        chat = recentChat?.title?.ifBlank { "未命名对话" }?.take(24) ?: "暂无会话",
        memory = "Atom " + atoms.size + " · Recall " + recalls.size,
        runtime = when {
            activeTasks.isNotEmpty() && currentModel != null -> currentModel + " · " + activeTasks.size + " task"
            activeTasks.isNotEmpty() -> activeTasks.size.toString() + " task"
            else -> settings.providers.size.toString() + " Provider · 空闲"
        },
        home = "生活首页 · 今日活动 " + home.todayActivityCount,
        moment = recentPost?.let {
            val body = it.post.body?.trim()?.takeIf(String::isNotEmpty)?.take(20)
            body ?: (it.post.authorLabel + " 的动态")
        } ?: "暂无动态",
        mailbox = if (home.readyLetters > 0) "可拆 " + home.readyLetters else "暂无可拆信",
        habitat = latestActivity?.let { it.title.take(24) } ?: "暂无活动",
        core = buildString {
            append(if (activeTasks.isEmpty()) "Runtime 空闲" else "Runtime " + activeTasks.size)
            if (home.pendingHuman > 0) append(" · 待确认 ").append(home.pendingHuman)
        },
    )
}

private data class ArmillaryDestination(
    val key: String,
    val name: String,
    val aliases: List<String>,
    val activate: () -> Unit,
) {
    fun matches(query: String): Boolean {
        val needle = query.trim().lowercase()
        return needle.isNotEmpty() && (name.lowercase().contains(needle) || aliases.any { it.lowercase().contains(needle) })
    }
}

private fun armillaryDestinations(
    open: (Screen) -> Unit,
    switch: (SetAxis) -> Unit,
    current: () -> Unit,
): List<ArmillaryDestination> = listOf(
    ArmillaryDestination("chat", "叙说", listOf("聊天", "chat")) { switch(SetAxis.CHAT) },
    ArmillaryDestination("memory", "记忆之宇 / 忆脉", listOf("记忆", "忆脉", "memory")) { switch(SetAxis.MEMORY) },
    ArmillaryDestination("runtime", "设置 / Provider / Runtime", listOf("设置", "provider", "模型", "runtime")) { open(Screen.Setting) },
    ArmillaryDestination("home", "此间", listOf("首页", "home")) { switch(SetAxis.HOME) },
    ArmillaryDestination("moment", "此刻", listOf("动态", "moment", "now")) { open(Screen.SetMoments) },
    ArmillaryDestination("mailbox", "信箱", listOf("未来信", "mailbox")) { open(Screen.Mailbox) },
    ArmillaryDestination("habitat", "栖所", listOf("房间", "activity", "habitat")) { switch(SetAxis.CORE) },
    ArmillaryDestination("core", "星核 / Daddy Home", listOf("星核", "daddy", "core")) { open(Screen.DaddyHome) },
    ArmillaryDestination("armillary", "万象", listOf("总导航", "directory", "万象")) { current() },
)

@Composable
private fun ArmillaryInstrument(
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    open: (Screen) -> Unit,
    switch: (SetAxis) -> Unit,
) {
    val ink = Infoset.palette.line2
    val reduced = Infoset.env.reducedMotion
    val clock = rememberAmbientSeconds()
    val progress by animateFloatAsState(if (expanded) 1f else 0f, tween(if (reduced) 0 else 320), label = "万象四环")
    BoxWithConstraints(Modifier.fillMaxSize().testTag("software.armillary.instrument")
        .semantics {
            contentDescription = "万象四环"
            stateDescription = if (expanded) "分离圆环" else "同心圆"
            customActions = listOf(CustomAccessibilityAction(if (expanded) "合拢四环" else "展开四环") {
                setExpanded(!expanded)
                true
            })
        }.pointerInput(Unit) {
            val threshold = 42.dp.toPx()
            val edge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x < edge || down.position.x > size.width - edge) return@awaitEachGesture
                do {
                    val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                    val point = event.changes.singleOrNull() ?: break
                    if (point.id != down.id || point.isConsumed) break
                    val delta = point.position - down.position
                    val dx = kotlin.math.abs(delta.x)
                    val dy = kotlin.math.abs(delta.y)
                    if (dx >= threshold && dx >= dy) break
                    if (dy >= threshold && dy > dx * 1.5f) {
                        point.consume()
                        setExpanded(delta.y < 0)
                        break
                    }
                } while (point.pressed)
            }
        }) {
        val width = maxWidth
        val height = maxHeight
        val cx = width * .5f
        val cy = height * .5f
        val outer = minOf(width * .31f, height * .33f, 220.dp)
        val nodes = listOf(
            OrbitNode("星核", 0, -118) { open(Screen.DaddyHome) },
            OrbitNode("设置", 0, 60) { open(Screen.Setting) },
            OrbitNode("记忆之宇", 1, -75) { switch(SetAxis.MEMORY) },
            OrbitNode("叙说", 1, 138) { switch(SetAxis.CHAT) },
            OrbitNode("此刻", 2, -28) { open(Screen.SetMoments) },
            OrbitNode("信箱", 2, 12) { open(Screen.Mailbox) },
            OrbitNode("此间", 2, 96) { switch(SetAxis.HOME) },
            OrbitNode("栖所", 3, -161) { switch(SetAxis.CORE) },
            OrbitNode("万象", 3, 175) { setExpanded(!expanded) },
        )
        val groups = nodes.groupBy { it.ring }
        val groupNames = listOf("运行", "对话与记忆", "共同生活", "空间")
        val compactRadii = listOf(.17f, .39f, .68f, 1f)
        val columnWidth = minOf(100.dp, width * .235f)
        val rowStep = minOf(38.dp, height / 16)
        val palette = Infoset.palette
        fun radius(i: Int) = androidx.compose.ui.unit.lerp(
            outer * compactRadii[i], minOf(width, height) * (.19f + .014f * i), progress)
        fun centerY(i: Int) = androidx.compose.ui.unit.lerp(cy, height * ((i + .5f) / 4f), progress)
        fun radiusY(i: Int) = radius(i) * cos(1.22173f * progress)
        val faintLine = palette.lineFaint
        val accentColor = palette.accent
        Canvas(Modifier.fillMaxSize()) {
            val fieldCenter = Offset(center.x, androidx.compose.ui.unit.lerp(cy, 5.dp, progress).toPx())
            val fieldGlow = minOf(size.width, size.height) * .42f
            drawCircle(
                Brush.radialGradient(
                    listOf(
                        accentColor.copy(alpha = .085f),
                        palette.steel.copy(alpha = .025f),
                        Color.Transparent,
                    ),
                    center = fieldCenter,
                    radius = fieldGlow,
                ),
                fieldGlow,
                fieldCenter,
            )
            drawLine(faintLine.copy(alpha = .72f), Offset(center.x, 0f), Offset(center.x, size.height), .7.dp.toPx())
            drawLine(
                faintLine.copy(alpha = .38f),
                Offset(0f, fieldCenter.y),
                Offset(size.width, fieldCenter.y),
                .55.dp.toPx(),
            )
            for (i in compactRadii.indices) {
                val rx = radius(i).toPx()
                val ry = radiusY(i).toPx()
                val y = centerY(i).toPx()
                val topLeft = Offset(center.x - rx, y - ry)
                val ovalSize = Size(rx * 2, ry * 2)
                val ringTint = when (i) {
                    0 -> palette.accent
                    1 -> palette.steel
                    2 -> palette.accent
                    else -> palette.gold
                }
                drawOval(
                    palette.lineFaint.copy(alpha = .78f),
                    topLeft,
                    ovalSize,
                    style = Stroke(.75.dp.toPx()),
                )
                drawArc(
                    ringTint.copy(alpha = .18f),
                    180f,
                    180f,
                    false,
                    topLeft,
                    ovalSize,
                    style = Stroke(1.45.dp.toPx()),
                )
                drawArc(
                    ringTint.copy(alpha = .62f),
                    0f,
                    180f,
                    false,
                    topLeft,
                    ovalSize,
                    style = Stroke(1.05.dp.toPx()),
                )
                drawArc(
                    Color.White.copy(alpha = if (palette.night) .22f else .34f),
                    24f + i * 17f,
                    42f,
                    false,
                    topLeft,
                    ovalSize,
                    style = Stroke(.65.dp.toPx()),
                )
                repeat(48) { k ->
                    val a = k * 6.283185f / 48
                    val major = k % 6 == 0
                    val tick = if (major) 3.dp.toPx() else 1.15.dp.toPx()
                    val at = Offset(center.x + rx * cos(a), y + ry * sin(a))
                    val normal = Offset(cos(a), sin(a))
                    drawLine(
                        (if (major) ringTint else ink).copy(alpha = if (major) .52f else ink.alpha * .38f),
                        at - normal * tick * .35f,
                        at + normal * tick,
                        if (major) .75.dp.toPx() else .55.dp.toPx(),
                    )
                }
            }
            drawCircle(
                Brush.radialGradient(
                    listOf(Color.White, accentColor, palette.ink),
                    center = fieldCenter - Offset(1.4.dp.toPx(), 1.6.dp.toPx()),
                    radius = 6.2.dp.toPx(),
                ),
                4.2.dp.toPx(),
                fieldCenter,
            )
            drawCircle(accentColor.copy(alpha = .52f), 8.dp.toPx(), fieldCenter, style = Stroke(.7.dp.toPx()))
        }
        for ((ring, members) in groups) {
            val right = ring % 2 == 0
            val columnX = if (right) width - columnWidth else 0.dp
            val firstY = height * ((ring + .5f) / 4f) - rowStep * ((members.size - 1) * .5f)
            if (progress > .7f) {
                Box(Modifier.offset(columnX, firstY - rowStep * .5f - 19.dp).width(columnWidth),
                    contentAlignment = if (right) Alignment.CenterStart else Alignment.CenterEnd) {
                    IText(groupNames[ring], Infoset.type.label, color = palette.ink2)
                }
            }
            members.forEachIndexed { index, node ->
                val bearing = node.bearing * .017453293f
                val labelWidth = minOf(columnWidth, (node.name.length * 16 + 12).dp)
                val compactX = (cx + minOf(width * .42f, outer + 50.dp) * cos(bearing) - labelWidth / 2)
                    .coerceIn(0.dp, width - labelWidth)
                val compactY = cy + minOf(height * .42f, outer + 54.dp) * sin(bearing)
                val x = androidx.compose.ui.unit.lerp(compactX, if (right) columnX else columnWidth - labelWidth, progress)
                val y = androidx.compose.ui.unit.lerp(compactY, firstY + rowStep * index, progress)
                val period = 70f + ring * 23f
                fun angle(): Float {
                    val phase = if (reduced) 0f else clock.value % period * 6.283185f / period
                    return bearing + sin(phase) * .035f + progress * (if (ring % 2 == 0) phase else -phase)
                }
                val body = when (ring) { 2 -> palette.steel; 3 -> palette.gold; else -> palette.accent }
                Canvas(Modifier.fillMaxSize()) {
                    val a = angle()
                    val depth = (.5f + .5f * sin(a)).coerceIn(0f, 1f)
                    val at = Offset((cx + radius(ring) * cos(a)).toPx(), (centerY(ring) + radiusY(ring) * sin(a)).toPx())
                    val compactEnd = if (cos(bearing) > 0f) x else x + labelWidth
                    val endX = androidx.compose.ui.unit.lerp(compactEnd, if (right) x else x + labelWidth, progress)
                    val end = Offset(endX.toPx(), y.toPx())
                    val elbow = Offset(at.x + (end.x - at.x) * .68f, end.y)
                    val leader = palette.line.copy(alpha = .44f + depth * .34f)
                    drawLine(leader, at, elbow, .7.dp.toPx())
                    drawLine(leader, elbow, end, .7.dp.toPx())

                    val baseRadius = 5.1f + ((index + ring) % 3) * .85f
                    val r = (baseRadius * (.86f + depth * .22f)).dp.toPx()
                    val halo = r * (2.5f + .45f * depth)
                    drawCircle(
                        Brush.radialGradient(
                            listOf(body.copy(alpha = .24f + depth * .08f), body.copy(alpha = 0f)),
                            center = at,
                            radius = halo,
                        ),
                        halo,
                        at,
                    )
                    drawCircle(
                        Brush.radialGradient(
                            listOf(
                                Color.White.copy(alpha = .96f),
                                body.copy(alpha = .98f),
                                palette.ink.copy(alpha = .96f),
                            ),
                            center = at - Offset(r * .34f, r * .38f),
                            radius = r * 1.68f,
                        ),
                        r,
                        at,
                    )
                    drawArc(
                        palette.paper.copy(alpha = .34f),
                        202f,
                        104f,
                        false,
                        Offset(at.x - r * .82f, at.y - r * .34f),
                        Size(r * 1.64f, r * .68f),
                        style = Stroke(.62.dp.toPx()),
                    )
                    drawCircle(body.copy(alpha = .68f), r + .85.dp.toPx(), at, style = Stroke(.7.dp.toPx()))

                    when (node.name) {
                        "记忆之宇", "叙说" -> {
                            drawOval(
                                palette.line2.copy(alpha = .72f),
                                Offset(at.x - r * 1.72f, at.y - r * .55f),
                                Size(r * 3.44f, r * 1.10f),
                                style = Stroke(.65.dp.toPx()),
                            )
                        }
                        "此刻" -> {
                            val companion = at + Offset(r * 1.45f, -r * .78f)
                            drawCircle(body.copy(alpha = .22f), r * .88f, companion)
                            drawCircle(Color.White.copy(alpha = .82f), r * .26f, companion)
                        }
                        "栖所" -> {
                            repeat(4) { tickIndex ->
                                val ta = tickIndex * 1.5707964f
                                val start = at + Offset(cos(ta), sin(ta)) * (r * 1.18f)
                                val finish = at + Offset(cos(ta), sin(ta)) * (r * 1.46f)
                                drawLine(palette.gold.copy(alpha = .82f), start, finish, .72.dp.toPx())
                            }
                        }
                        "星核" -> drawCircle(
                            palette.accent.copy(alpha = .46f),
                            r * 1.55f,
                            at,
                            style = Stroke(.8.dp.toPx()),
                        )
                    }
                }
                Box(Modifier.offset {
                    val a = angle()
                    IntOffset((cx + radius(ring) * cos(a) - 20.dp).roundToPx(),
                        (centerY(ring) + radiusY(ring) * sin(a) - 20.dp).roundToPx())
                }.size(40.dp).clickable(role = Role.Button, onClick = node.activate)
                    .semantics { contentDescription = node.name + "节点" })
                Box(Modifier.zIndex(1f).offset(x, y - rowStep / 2).width(labelWidth).height(rowStep)
                    .clickable(role = Role.Button, onClick = node.activate),
                    contentAlignment = if (progress < .5f) Alignment.Center else if (right) Alignment.CenterStart else Alignment.CenterEnd) {
                    IText(node.name, Infoset.type.body, color = palette.ink)
                }
            }
        }
    }
}

@Composable
private fun DirectoryAction(label: String, action: () -> Unit) {
    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClick = action),
        contentAlignment = Alignment.CenterStart) { IText(label, Infoset.type.action) }
}
