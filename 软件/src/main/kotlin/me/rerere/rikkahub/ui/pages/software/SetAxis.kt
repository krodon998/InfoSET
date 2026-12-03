package me.rerere.rikkahub.ui.pages.software

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animateFloatAsState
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
import kotlin.math.pow
import kotlin.math.sin
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.context.LocalSettings

internal enum class SetAxis(val label: String) {
    HOME("此间"), CHAT("叙说"), MEMORY("记忆之宇"), CORE("星核"), ARMILLARY("万象")
}

@Composable
internal fun SetAxisFrame(selected: SetAxis, primary: Boolean, select: (SetAxis) -> Unit, content: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 980.dp
        val show = primary && !(selected == SetAxis.CHAT && WindowInsets.ime.getBottom(LocalDensity.current) > 0)
        Row(Modifier.fillMaxSize()) {
            if (wide && show) SoftwareVisualHost {
                AxisRail(selected, select, wide = true)

            }
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth().weight(1f)) { content() }
                if (!wide && show) SoftwareVisualHost {
                    AxisRail(selected, select, wide = false)

                }
            }
        }
    }
}

@Composable
private fun AxisRail(selected: SetAxis, select: (SetAxis) -> Unit, wide: Boolean) {
    val palette = Infoset.palette
    val at by animateFloatAsState(selected.ordinal.toFloat(),
        if (Infoset.env.reducedMotion) snap() else spring(dampingRatio = .75f, stiffness = 120f),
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
            val halo = 14.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(palette.accent.copy(alpha = .35f),
                palette.accent.copy(alpha = 0f)), center, halo), halo, center)
            drawCircle(palette.accent.copy(alpha = .10f), 8.5.dp.toPx(), center)
            drawCircle(palette.base, 4.5.dp.toPx(), center)
            drawCircle(palette.accent, 4.5.dp.toPx(), center, style = Stroke(1.dp.toPx()))
            drawCircle(palette.accent, 2.dp.toPx(), center)
        }.selectableGroup()
        if (wide) Column(rail.fillMaxSize().padding(top = top)) {
            SetAxis.entries.forEach { AxisItem(it, selected, select, Modifier.fillMaxWidth().height(step), true) }
        } else Row(rail.fillMaxWidth()) {
            SetAxis.entries.forEach { AxisItem(it, selected, select, Modifier.weight(1f).height(step), false) }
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
        Column(Modifier.fillMaxSize().background(Infoset.palette.base).statusBarsPadding()
            .then(if (tab == SetAxis.CORE) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            IText(tab.label, Infoset.type.heading)
            if (tab == SetAxis.CORE) {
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
                DirectoryAction("去栖所看活动记录") { open(Screen.Habitat) }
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
                val projection = rememberArmillaryProjection()
                androidx.compose.material3.OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    label = { IText("找一个 Surface", Infoset.type.bodySmall) },
                    modifier = Modifier.fillMaxWidth().testTag("software.armillary.search"),
                )
                if (query.isNotBlank()) {
                    val matches = armillaryDestinations(open, switch, { query = "" })
                        .filter { destination -> destination.matches(query) }
                    if (matches.isEmpty()) {
                        IText("没有匹配的功能入口。", Infoset.type.bodySmall, color = Infoset.palette.ink2)
                    } else {
                        matches.forEach { destination ->
                            DirectoryAction(
                                destination.name + projection.statusFor(destination.key)?.let { " · " + it }.orEmpty(),
                                destination.activate,
                            )
                        }
                    }
                    IText("这里只找功能入口，不搜索聊天、信箱、记忆或其他 App 正文。", Infoset.type.micro, color = Infoset.palette.ink2)
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ArmillaryInstrument(expanded, { next ->
                        writes.launch {
                            store.update { it.copy(infoOsSettings = it.infoOsSettings.copy(armillaryExpanded = next)) }
                        }
                    }, open, switch, projection)
                }
            }
        }
    }
}

private data class OrbitNode(
    val name: String,
    val domain: String,
    val ring: Int,
    val angle: Float,
    val left: Boolean,
    val status: String?,
    val activate: (() -> Unit)?,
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
    ArmillaryDestination("habitat", "栖所", listOf("房间", "activity", "habitat")) { open(Screen.Habitat) },
    ArmillaryDestination("core", "星核 / Daddy Home", listOf("星核", "daddy", "core")) { open(Screen.DaddyHome) },
    ArmillaryDestination("armillary", "万象", listOf("总导航", "directory", "万象")) { current() },
)

@Composable
private fun ArmillaryInstrument(
    expanded: Boolean,
    setExpanded: (Boolean) -> Unit,
    open: (Screen) -> Unit,
    switch: (SetAxis) -> Unit,
    projection: ArmillaryProjection,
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
        // The four surfaces share one coordinate system. Each label and its leader
        // follow the same point while the orbital planes tilt and separate.
        val width = maxWidth
        val height = maxHeight
        val cx = width * .5f
        val cy = height * .5f
        val span = minOf(width, height)
        val nodes = listOf(
            OrbitNode("星核 / Daddy Home", "星核", 0, -.72f, true, projection.core) { open(Screen.DaddyHome) },
            OrbitNode("设置 / Runtime", "运行", 0, .82f, false, projection.runtime) { open(Screen.Setting) },
            OrbitNode("叙说", "叙说", 1, -2.18f, true, projection.chat) { switch(SetAxis.CHAT) },
            OrbitNode("记忆之宇", "忆脉", 1, .82f, false, projection.memory) { switch(SetAxis.MEMORY) },
            OrbitNode("此刻", "同轨", 2, -1.35f, false, projection.moment) { open(Screen.SetMoments) },
            OrbitNode("信箱", "同轨", 2, .65f, false, projection.mailbox) { open(Screen.Mailbox) },
            OrbitNode("此间", "同轨", 2, 2.55f, true, projection.home) { switch(SetAxis.HOME) },
            OrbitNode("栖所", "生活", 3, -.65f, false, projection.habitat) { open(Screen.Habitat) },
            OrbitNode("万象", "总导航", 3, 1.65f, true, "当前") { setExpanded(true) },
        )
        val (leftNodes, rightNodes) = nodes.partition { it.left }
        val sideWidth = minOf(112.dp, width * .28f)
        val gutterRadius = (cx - sideWidth - 24.dp).coerceAtLeast(0.dp)
        val upperLeft = leftNodes.count { it.ring < 2 }
        val upperRight = rightNodes.count { it.ring < 2 }
        val upperRows = maxOf(upperLeft, upperRight)
        val lowerRows = maxOf(leftNodes.size - upperLeft, rightNodes.size - upperRight)
        val rowHeight = (height * .12f).coerceIn(58.dp, 78.dp)
        val bankRadius = minOf(span * .38f, (height - rowHeight * (upperRows + lowerRows)) * .5f - 24.dp)
        val useBanks = bankRadius > gutterRadius
        val outer = if (useBanks) bankRadius else minOf(span * .38f, gutterRadius)
        val compactY = if (useBanks) cy + rowHeight * ((upperRows - lowerRows) * .5f) else cy
        // First tuck the circles between the side columns, then spread the rings and labels.
        val tuck = if (useBanks) (progress / .4f).coerceIn(0f, 1f) else 0f
        val spread = if (useBanks) ((progress - .4f) / .6f).coerceIn(0f, 1f) else progress
        val compactWidth = if (useBanks) minOf(180.dp, width * .46f) else sideWidth
        val cardWidth = compactWidth + (sideWidth - compactWidth) * tuck
        val tuckedRadius = outer + (minOf(outer, gutterRadius) - outer) * tuck
        val expandedRadius = minOf(span * .212f, gutterRadius)
        fun radius(ring: Int): androidx.compose.ui.unit.Dp {
            val compact = tuckedRadius * when (ring) {
                0 -> .26f
                1 -> .48f
                2 -> .74f
                else -> 1f
            }
            val separated = expandedRadius * ((.17f + ring * .014f) / .212f)
            return compact + (separated - compact) * spread
        }
        fun centerY(ring: Int) = compactY + (height * (.15f + ring * .23f) - compactY) * spread
        fun radiusY(ring: Int) = radius(ring) * cos(1.22173f * progress)
        val accent = Infoset.palette.accent
        val faint = Infoset.palette.lineFaint
        Canvas(Modifier.fillMaxSize()) {
            drawLine(faint, Offset(center.x, 0f), Offset(center.x, size.height), 1.dp.toPx())
            for (ring in 0..3) {
                val rx = radius(ring).toPx()
                val ry = radiusY(ring).toPx()
                val y = centerY(ring).toPx()
                drawOval(ink, Offset(center.x - rx, y - ry), Size(rx * 2, ry * 2), style = Stroke(1.dp.toPx()))
            }
            drawCircle(accent, 3.dp.toPx(), Offset(center.x, (compactY + (height * .04f - compactY) * spread).toPx()))
        }
        val palette = Infoset.palette
        for ((index, node) in nodes.withIndex()) {
            val ring = node.ring
            val period = 70f * ((.14f + .08f * ring) / .14f).pow(1.5f)
            val direction = if (ring % 2 == 0) 1f else -1f
            fun angle() = node.angle + direction * (if (reduced) 0f else clock.value % period) * 6.283185f / period
            val body = when (ring) {
                1 -> palette.accent
                2 -> palette.steel
                3 -> palette.gold
                else -> accent
            }
            val side = if (node.left) leftNodes else rightNodes
            val indexOnSide = side.indexOf(node)
            val expandedSlot = height / side.size
            val sideY = expandedSlot * indexOnSide
            val upperCount = if (node.left) upperLeft else upperRight
            val bankY = if (node.ring < 2) {
                compactY - outer - 24.dp - rowHeight * (upperCount - indexOnSide)
            } else {
                compactY + outer + 24.dp + rowHeight * (indexOnSide - upperCount)
            }
            val slotHeight = if (useBanks) rowHeight + (expandedSlot - rowHeight) * spread else expandedSlot
            val labelY = if (useBanks) bankY + (sideY - bankY) * spread else sideY
            val labelX = if (node.left) 0.dp else width - cardWidth
            val endX = if (node.left) cardWidth else labelX
            Canvas(Modifier.fillMaxSize()) {
                val theta = angle()
                val depth = (sin(theta) + 1f) / 2f
                val at = Offset((cx + radius(ring) * cos(theta)).toPx(), (centerY(ring) + radiusY(ring) * sin(theta)).toPx())
                val r = (4.2f + ((index * 5) % 9) * .6f).dp.toPx() * (.82f + depth * .3f)
                drawLine(ink.copy(alpha = ink.alpha * (.5f + .5f * depth)), at, Offset(endX.toPx(), (labelY + slotHeight * .5f).toPx()))
                drawCircle(Brush.radialGradient(
                    listOf(Color.White, body, palette.ink), center = at - Offset(r * .35f, r * .35f), radius = r * 1.65f
                ), radius = r, center = at, alpha = .55f + depth * .45f)
            }
            val activate = node.activate
            if (activate != null) Box(Modifier.offset {
                val theta = angle()
                IntOffset((cx + radius(ring) * cos(theta) - 24.dp).roundToPx(),
                    (centerY(ring) + radiusY(ring) * sin(theta) - 24.dp).roundToPx())
            }.size(48.dp)
                .clickable(role = Role.Button, onClickLabel = node.name, onClick = activate)
                .semantics { contentDescription = node.name + "节点" })
            Column(Modifier.zIndex(1f).offset(labelX, labelY).width(cardWidth).height(slotHeight)
                .then(if (activate != null) Modifier.clickable(role = Role.Button, onClick = activate) else Modifier)
                .padding(horizontal = 3.dp), horizontalAlignment = if (node.left) Alignment.End else Alignment.Start,
                verticalArrangement = Arrangement.Center) {
                IText(node.domain, Infoset.type.mono, color = Infoset.palette.ink2)
                IText(node.name, Infoset.type.label,
                    color = if (node.activate == null) Infoset.palette.ink2 else accent)
                node.status?.let { status ->
                    IText(status, Infoset.type.micro,
                        color = Infoset.palette.ink2, maxLines = 2)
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
