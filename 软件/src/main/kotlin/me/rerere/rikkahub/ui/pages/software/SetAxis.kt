package me.rerere.rikkahub.ui.pages.software

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.pages.software.visual.Glyph
import me.rerere.rikkahub.ui.pages.software.visual.GlyphIcon
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.PlateTitle
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.RoundSearch
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.aireCore
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.pressSink
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import org.koin.compose.koinInject
import kotlin.math.cos
import kotlin.math.sin

// Insets belong to interactive content. Never pad the whole route or its canvas.
internal val LocalSoftwareDockInset = compositionLocalOf { 0.dp }
internal val FloatingDockHeight = 78.dp

internal enum class SetAxis(val label: String) {
    HOME("此间"),
    CHAT("叙说"),
    MEMORY("记忆之宇"),
    CORE("栖所"),
    ARMILLARY("万象")
}

internal enum class SetAxisMotion { NONE, RESELECT, SWITCH }

internal fun setAxisMotion(from: SetAxis, to: SetAxis, reducedMotion: Boolean): SetAxisMotion = when {
    reducedMotion -> SetAxisMotion.NONE
    from == to -> SetAxisMotion.RESELECT
    else -> SetAxisMotion.SWITCH
}

internal fun setAxisTravelBack(from: SetAxis, to: SetAxis): Boolean =
    to.ordinal < from.ordinal

@Composable
internal fun SetAxisFrame(
    selected: SetAxis,
    primary: Boolean,
    select: (SetAxis) -> Unit,
    content: @Composable () -> Unit
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 980.dp
        val bottomRail = primary && !wide
        val primaryFraction by animateFloatAsState(
            if (primary) 1f else 0f,
            if (systemReducedMotion()) snap() else tween(InfosetMotion.MICRO, easing = InfosetMotion.Std),
            label = "SET navigation chrome",
        )
        val backdrop = rememberHazeState()
        val glass = bottomRail && Build.VERSION.SDK_INT >= 33 && !systemReducedMotion() && !dockPowerLimited()
        val railClick: (SetAxis) -> Unit = { if (primary) select(it) }
        Row(Modifier.fillMaxSize()) {
            if (wide && primaryFraction > 0f) {
                Box(Modifier.width(128.dp * primaryFraction).clipToBounds()) {
                    SoftwareVisualHost { AxisRail(selected, railClick, wide = true) }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val capture = if (glass) Modifier.hazeSource(backdrop) else Modifier
                CompositionLocalProvider(
                    LocalSoftwareDockInset provides if (bottomRail) FloatingDockHeight else 0.dp
                ) {
                    Box(Modifier.fillMaxSize().then(capture)) { content() }
                }
                // The keyboard covers the bottom of this edge-to-edge frame. Keep the rail
                // underneath it so each uncovered pixel is already painted during IME dismissal.
                if (!wide && primaryFraction > 0f) {
                    Box(Modifier.align(Alignment.BottomCenter).graphicsLayer {
                        translationY = size.height * (1f - primaryFraction)
                        alpha = primaryFraction
                    }) {
                        SoftwareVisualHost {
                            AxisRail(
                                selected,
                                railClick,
                                wide = false,
                                backdrop = if (glass) backdrop else null
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SetDirectoryPage(tab: SetAxis, open: (Screen) -> Unit, switch: (SetAxis) -> Unit) {
    SoftwareVisualHost {
        val palette = Infoset.palette
        val ground = if (tab == SetAxis.ARMILLARY) {
            Modifier.drawWithCache {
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
            }
        } else {
            Modifier.background(palette.base)
        }
        val clearance = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).add(
            WindowInsets(bottom = LocalSoftwareDockInset.current)
        ).union(WindowInsets.ime)
        var shakeOpen by remember(tab) { mutableStateOf(false) }
        if (shakeOpen) {
            Box(Modifier.fillMaxSize().background(if (palette.night) palette.base else observatoryPaper).windowInsetsPadding(clearance)) {
                ShakeLifeSurface(
                    onDismiss = { shakeOpen = false },
                    onImport = {
                        shakeOpen = false
                        open(Screen.SourceMigration)
                    },
                )
            }
            return@SoftwareVisualHost
        }
        val coreBottom = if (tab == SetAxis.CORE) {
            Modifier.padding(bottom = 24.dp).windowInsetsPadding(clearance)
        } else {
            Modifier
        }
        Column(
            Modifier.fillMaxSize().then(ground).statusBarsPadding()
                .then(if (tab == SetAxis.CORE) Modifier.fadingScroll(rememberScrollState()) else Modifier)
                .padding(start = 24.dp, end = 24.dp, top = 24.dp)
                .then(coreBottom),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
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
                IText(
                    records?.let { if (it.isEmpty()) "暂无授权记录" else "授权记录 · ${it.size}" } ?: "读取中…",
                    Infoset.type.bodySmall
                )
                DirectoryAction("查看能力与授权") { open(Screen.DaddyHome) }
                DirectoryAction("去栖所看活动记录") { switch(SetAxis.CORE) }
                val operations = koinInject<CrossAppOperationRepository>()
                val pending by remember(operations) { operations.observeWaitingForHumanCount() }
                    .collectAsStateWithLifecycle(initialValue = null)
                IText("任务审阅", Infoset.type.section)
                IText(pending?.let { if (it == 0) "暂无待确认操作" else "待本人确认 · $it" } ?: "读取中…", Infoset.type.bodySmall)
                DirectoryAction("查看跨应用操作") { open(Screen.CrossAppOperations) }
            } else {
                val savedForm = LocalSettings.current.infoOsSettings.armillaryExpanded
                // Start the return spring at finger-up. Disk writes must not steer the instrument.
                var expanded by remember { mutableStateOf(savedForm) }
                var chosen by remember { mutableStateOf(false) }
                LaunchedEffect(savedForm) {
                    if (!chosen) expanded = savedForm
                    if (savedForm == expanded) chosen = false
                }
                val store = koinInject<SettingsStore>()
                val writes = koinInject<AppScope>()
                fun setExpanded(next: Boolean) {
                    if (expanded == next) return
                    chosen = true
                    expanded = next
                    writes.launch {
                        store.update {
                            it.copy(infoOsSettings = it.infoOsSettings.copy(armillaryExpanded = next))
                        }
                    }
                }
                var query by rememberSaveable { mutableStateOf("") }
                var searching by rememberSaveable { mutableStateOf(false) }
                val focusManager = LocalFocusManager.current
                fun closeSearch() {
                    focusManager.clearFocus()
                    searching = false
                    query = ""
                }
                BackHandler(enabled = searching) { closeSearch() }
                SearchHeader(searching, Infoset.env.reducedMotion || Infoset.env.lowGpu) { openSearch ->
                    if (openSearch) {
                        SearchCapsule(
                            query,
                            { query = it },
                            "搜索功能入口",
                            ::closeSearch,
                            active = searching,
                            field = Modifier.testTag("software.armillary.search"),
                            back = Modifier.testTag("software.armillary.searchToggle"),
                        )
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            PlateTitle(
                                tab.label, "Atlas", Modifier.weight(1f),
                                titleModifier = Modifier.testTag("software.armillary.title")
                                    // The rings provide the feedback. Keep the title visually still.
                                    .clickable(
                                        interactionSource = null,
                                        indication = null,
                                        enabled = !searching,
                                        onClickLabel = if (expanded) "切换到同心圆" else "切换到层级圆",
                                    ) { setExpanded(!expanded) },
                            )
                            RoundSearch(
                                "搜索万象",
                                Modifier.testTag("software.armillary.searchToggle")
                            ) { searching = true }
                        }
                    }
                }
                val destinations = armillaryDestinations(open, switch, ::closeSearch) { shakeOpen = true }
                if (searching) {
                    val projection = rememberArmillaryProjection()
                    val matches = destinations.filter { query.isBlank() || it.matches(query) }
                    // Keep the scrolling viewport under the floating dock. Only the final
                    // item needs enough trailing space to clear both the dock and IME.
                    Column(Modifier.fillMaxWidth().weight(1f).fadingScroll(rememberScrollState())
                        .windowInsetsPadding(clearance).padding(bottom = 24.dp)) {
                        if (matches.isEmpty()) IText("没有匹配的功能入口。", Infoset.type.bodySmall)
                        matches.forEach { destination ->
                            DirectoryAction(destination.name, projection.statusFor(destination.key)) {
                                closeSearch()
                                destination.activate()
                            }
                        }
                    }
                } else {
                    Column(Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(clearance).padding(bottom = 12.dp)) {
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            ArmillaryInstrument(expanded, ::setExpanded, open, switch) { shakeOpen = true }
                        }
                    }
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
    val home = rememberHomeProjection(includeRuntime = true)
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
        return needle.isNotEmpty() &&
            (name.lowercase().contains(needle) || aliases.any { it.lowercase().contains(needle) })
    }
}

private fun armillaryDestinations(
    open: (Screen) -> Unit,
    switch: (SetAxis) -> Unit,
    current: () -> Unit,
    shake: () -> Unit,
): List<ArmillaryDestination> = listOf(
    ArmillaryDestination("chat", "叙说", listOf("聊天", "chat")) { switch(SetAxis.CHAT) },
    ArmillaryDestination("memory", "记忆之宇 / 忆脉", listOf("记忆", "忆脉", "memory")) { switch(SetAxis.MEMORY) },
    ArmillaryDestination(
        "runtime",
        "设置 / Provider / Runtime",
        listOf("设置", "provider", "模型", "runtime")
    ) { open(Screen.Setting) },
    ArmillaryDestination("home", "此间", listOf("首页", "home")) { switch(SetAxis.HOME) },
    ArmillaryDestination("moment", "此刻", listOf("动态", "moment", "now")) { open(Screen.SetMoments) },
    ArmillaryDestination("mailbox", "信箱", listOf("未来信", "mailbox")) { open(Screen.Mailbox) },
    ArmillaryDestination("daybook", "日记", listOf("daybook", "普通日记")) { open(Screen.Diary) },
    ArmillaryDestination("agenda", "日历", listOf("agenda", "待办")) { open(Screen.Agenda) },
    ArmillaryDestination("reading", "书架", listOf("共读", "阅读", "作品", "reading")) { open(Screen.Reading) },
    ArmillaryDestination("shake", "天象台", listOf("摇一摇", "纸条", "随机池", "小奖励", "抽奖", "shake"), shake),
    ArmillaryDestination("nudge", "自主活动 / 街机", listOf("后台", "唤醒", "nudge")) { open(Screen.AutonomousActivity) },
    ArmillaryDestination("habitat", "栖所", listOf("房间", "收藏室", "栖所收藏", "activity", "habitat")) { switch(SetAxis.CORE) },
    ArmillaryDestination("core", "星核 / Daddy Home", listOf("星核", "daddy", "core")) { open(Screen.DaddyHome) },
    ArmillaryDestination("armillary", "万象", listOf("总导航", "directory", "万象")) { current() },
)

// These shortcuts share the search routes. Reserve their height so they cannot
// intercept taps on the orbit labels, including while the rings are separating.
@Composable
private fun ArmillaryInstrument(
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    open: (Screen) -> Unit,
    switch: (SetAxis) -> Unit,
    shake: () -> Unit,
) {
    val ink = Infoset.palette.line2
    val reduced = Infoset.env.reducedMotion || Infoset.env.thermalSevere || Infoset.env.lowGpu
    val rich = !Infoset.env.lowGpu && !Infoset.env.thermalSevere
    val clock = rememberAmbientSeconds(paused = reduced || !rich)
    val pull = remember { mutableFloatStateOf(Float.NaN) }
    val destination by rememberUpdatedState(setExpanded)
    val currentExpanded by rememberUpdatedState(expanded)
    // Move in geometry space. Easing the absolute spring a second time used to flatten
    // the end of a long drag and make the opposite direction feel instant.
    val progress by animateFloatAsState(
        if (pull.floatValue.isFinite()) {
            pull.floatValue
        } else if (expanded) {
            1f
        } else {
            0f
        },
        if (reduced || pull.floatValue.isFinite()) snap() else InfosetMotion.assemble(),
        visibilityThreshold = .0008f,
        label = "万象四环",
    )
    BoxWithConstraints(Modifier.fillMaxSize().testTag("software.armillary.instrument")
        .semantics {
            contentDescription = "万象四环"
            stateDescription = if (expanded) "分离圆环" else "同心圆"
            customActions = listOf(CustomAccessibilityAction(if (expanded) "合拢四环" else "展开四环") {
                setExpanded(!expanded)
                true
            })
        }.pointerInput(reduced) {
            val edge = 24.dp.toPx()
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.position.x < edge || down.position.x > size.width - edge) return@awaitEachGesture
                val threshold = ArmillaryMotion.threshold(size.height.toFloat(), density)
                val slop = maxOf(viewConfiguration.touchSlop, 12.dp.toPx()).coerceAtMost(threshold * .4f)
                val start = currentExpanded
                val startMotion = progress
                var grabbed = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        val point = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (event.changes.size != 1 || point.isConsumed) {
                            if (grabbed) point.consume()
                            break
                        }
                        val delta = point.position - down.position
                        val dx = kotlin.math.abs(delta.x)
                        val dy = kotlin.math.abs(delta.y)
                        if (!grabbed && dx >= threshold && dx >= dy) break
                        if (!grabbed && dy > slop && dy > dx * 1.55f) grabbed = true
                        if (grabbed) {
                            point.consume()
                            if (!reduced) {
                                val next = ArmillaryMotion.pull(startMotion, delta.y, threshold, slop)
                                pull.floatValue = next
                            }
                            if (!point.pressed && ArmillaryMotion.commits(start, dx, delta.y, threshold)) {
                                destination(delta.y < 0f)
                            }
                        }
                        if (!point.pressed) break
                    }
                } finally {
                    pull.floatValue = Float.NaN
                }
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
            OrbitNode("日记", 2, -103) { open(Screen.Diary) },
            OrbitNode("日历", 2, 151) { open(Screen.Agenda) },
            OrbitNode("书架", 3, -48) { open(Screen.Reading) },
            OrbitNode("天象台", 3, 40) { shake() },
            OrbitNode("栖所", 3, -161) { switch(SetAxis.CORE) },
        )
        val groups = nodes.groupBy { it.ring }
        val groupNames = listOf("运行", "对话与记忆", "共同生活", "空间")
        val compactRadii = remember { List(4, ArmillaryMotion::planRadius) }
        val ringTime = ArmillaryMotion.trackTime(progress)
        val phase = remember(ringTime) { FloatArray(4) { ArmillaryMotion.ringProgress(ringTime, it) } }
        val columnWidth = minOf(100.dp, width * .235f)
        val rowStep = minOf(38.dp, height / 16)
        val palette = Infoset.palette
        fun radius(i: Int) = androidx.compose.ui.unit.lerp(
            outer * compactRadii[i],
            minOf(width * .23f, outer * (compactRadii[i] * .30f + .49f)),
            phase[i]
        )
        fun centerY(i: Int) = androidx.compose.ui.unit.lerp(cy, height * ((i + .5f) / 4f), phase[i])
        fun radiusY(i: Int) = radius(i) * cos(ArmillaryMotion.TILT * phase[i])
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
                    24f + i * 17f + phase[i] * (if (i % 2 == 0) 96f else -96f),
                    42f + 22f * phase[i] * (1f - phase[i]),
                    false,
                    topLeft,
                    ovalSize,
                    style = Stroke(.65.dp.toPx()),
                )
                if (rich && rx > 0f && ry > 0f) {
                    // A staggered train of refracted lights shares the exact changing ellipse.
                    val sign = if (i % 2 == 0) 1f else -1f
                    val separation = phase[i].coerceIn(0f, 1f)
                    if (!reduced && separation > 0f && separation < 1f) {
                        // The particles retrace the same path if the hand reverses.
                        for (j in 0 until 36) {
                            val k = (separation * 1.35f - (j * 13 % 36) * .01f).coerceIn(0f, 1f)
                            val a = j * 2.39996f + sign * 2.8f * k
                            val orbit = Offset(center.x + rx * cos(a), y + ry * sin(a))
                            val at = fieldCenter + (orbit - fieldCenter) * k
                            val light = 4f * k * (1f - k) * (.62f + .32f * sin(a))
                            val tail = Offset(-sin(a) * rx, cos(a) * ry) * (.074f * light * sign)
                            drawLine(ringTint, at - tail, at, .74.dp.toPx(), alpha = light * .54f)
                            drawCircle(ringTint, (.5f + light * 1.2f).dp.toPx(), at, alpha = light)
                            if (j % 11 == 0) fourStar(at, 4.dp.toPx(), Color.White, light, palette.glow)
                        }
                    }
                    val head = i * 1.73f + sign * (clock.value * (.25f + i * .049f) + phase[i] * 2.4f)
                    val near = .68f + .32f * sin(head)
                    for (k in 0..20) {
                        val a = head - sign * k * .031f
                        val strength = (1f - k / 21f) * near
                        val at = Offset(center.x + rx * cos(a), y + ry * sin(a))
                        drawCircle(ringTint, (.46f + strength * 1.14f).dp.toPx(), at, alpha = strength * .78f)
                        if (k == 0) {
                            fourStar(at, (3f + 3f * near).dp.toPx(), ringTint, .94f, glow = palette.glow)
                        }
                    }
                }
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
            val coreRadius = minOf(15.dp.toPx(), outer.toPx() * .116f) * (1f - .76f * progress)
            aireCore(
                fieldCenter,
                coreRadius,
                palette,
                spin = .5f + clock.value * .23f + progress * 2.3f,
                ringTilt = -.32f - progress * .48f,
                detail = if (rich) 1f else .7f,
            )
        }
        for ((ring, members) in groups) {
            val right = ring % 2 == 0
            val columnX = if (right) width - columnWidth else 0.dp
            val firstY = height * ((ring + .5f) / 4f) - rowStep * ((members.size - 1) * .5f)
            val stage = phase[ring]
            val near = ArmillaryMotion.nearNames(stage)
            val column = ArmillaryMotion.columnNames(stage)
            val leaders = ((stage - .5f) * 2f).coerceIn(0f, 1f)
            val sideY = firstY - rowStep * .5f - 19.dp
            val headingX = androidx.compose.ui.unit.lerp(cx - columnWidth / 2, columnX, stage)
            val headingY = androidx.compose.ui.unit.lerp(cy - radius(ring) - 15.dp, sideY, stage)
            if (stage > 0f) {
                Box(
                    Modifier.offset(headingX, headingY).width(columnWidth).graphicsLayer {
                        alpha = (stage * 1.6f).coerceIn(0f, 1f)
                    },
                    contentAlignment = if (right) Alignment.CenterStart else Alignment.CenterEnd
                ) {
                    IText(groupNames[ring], Infoset.type.label, color = palette.ink2)
                }
            }
            members.forEachIndexed { index, node ->
                val bearing = node.bearing * .017453293f
                val labelWidth = minOf(columnWidth, (node.name.length * 16 + 12).dp)
                val compactX = (cx + minOf(width * .42f, outer + 50.dp) * cos(bearing) - labelWidth / 2)
                    .coerceIn(0.dp, width - labelWidth)
                val compactY = cy + minOf(height * .42f, outer + 54.dp) * sin(bearing)
                // The label moves between two anchors while invisible, never across other names.
                val inColumn = stage >= .5f
                val x = if (!inColumn) {
                    compactX
                } else if (right) {
                    columnX
                } else {
                    columnWidth - labelWidth
                }
                val y = if (!inColumn) compactY else centerY(ring) + rowStep * (index - (members.size - 1) * .5f)
                val period = ArmillaryMotion.period((outer * compactRadii[ring]).value)
                fun angle() = ArmillaryMotion.angle(bearing, ring, clock.value, period)
                val body = when (ring) {
                    2 -> palette.steel
                    3 -> palette.gold
                    else -> palette.accent
                }
                Canvas(Modifier.fillMaxSize()) {
                    val a = angle()
                    val depth = (.5f + .5f * sin(a)).coerceIn(0f, 1f)
                    val at =
                        Offset((cx + radius(ring) * cos(a)).toPx(), (centerY(ring) + radiusY(ring) * sin(a)).toPx())
                    val onRight = if (inColumn) right else cos(bearing) > 0f
                    val endX = if (onRight) x else x + labelWidth
                    val end = Offset(endX.toPx(), y.toPx())
                    val elbow = Offset(at.x + (end.x - at.x) * .55f, end.y)
                    val front = .45f + .55f * depth
                    val same = if ((cos(a) > 0f) == right) .9f else .3f
                    val leader = palette.line.copy(alpha = near * .36f + leaders * front * same)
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
                Box(
                    Modifier.offset {
                        val a = angle()
                        IntOffset(
                            (cx + radius(ring) * cos(a) - 20.dp).roundToPx(),
                            (centerY(ring) + radiusY(ring) * sin(a) - 20.dp).roundToPx()
                        )
                    }.size(40.dp).then(when (node.name) {
                        "书架" -> Modifier.testTag("software.armillary.reading")
                        "天象台" -> Modifier.testTag("software.armillary.shake")
                        else -> Modifier
                    }).clickable(role = Role.Button, onClick = node.activate)
                        .semantics { contentDescription = node.name + "节点" }
                )
                Box(
                    Modifier.zIndex(1f).offset(x, y - rowStep / 2).width(labelWidth).height(rowStep)
                        .graphicsLayer { alpha = near + column }
                        .clickable(enabled = near + column > .28f, role = Role.Button, onClick = node.activate),
                    // One centre for the painted label, its glass highlight and the hit target.
                    // The leader still lands on the near edge for each alternating column.
                    contentAlignment = Alignment.Center
                ) {
                    IText(node.name, Infoset.type.body, color = palette.ink)
                }
            }
        }
    }
}

@Composable
private fun DirectoryAction(label: String, status: String? = null, action: () -> Unit) {
    val source = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val palette = Infoset.palette
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .heightIn(min = 52.dp)
            .pressSink(source)
            .background(palette.sheet, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .clickable(source, indication = null, role = Role.Button, onClick = action)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            IText(label, Infoset.type.title)
            if (!status.isNullOrBlank()) IText(status, Infoset.type.label)
        }
        GlyphIcon(Glyph.Arrow, palette.accent)
    }
}
