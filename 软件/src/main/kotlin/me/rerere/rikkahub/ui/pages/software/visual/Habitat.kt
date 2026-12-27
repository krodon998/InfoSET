package me.rerere.rikkahub.ui.pages.software.visual
import androidx.compose.runtime.mutableStateOf
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Bookshelf01
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sin

/*
 * 栖所 · the atelier cutaway (Atlas §8.2). A two-storey house drawn as an architectural section;
 * scrolling down is walking downstairs and the page sinks from the life surface into the
 * observation surface:
 *   工作室 (what Aire is doing: real Activity Journal entries lie on the desk)
 *   收藏室 (display drawers; empty until Aire brings things back — no mock objects)
 *   机房   (Daddy Home behind a heavy door)
 *   保险箱 (the Private Vault, a dotted outline under the machine room, opened through the
 *           existing protected reader).
 */

/** Only the shared chrome follows the floor. The workshop retains its own palette. */
internal val LocalHabitatNight = compositionLocalOf<MutableState<Boolean>?> { null }

data class TraceUi(val id: String, val title: String, val category: String, val at: Long, val running: Boolean)

data class HabitatActivitySummaryUi(
    val label: String,
    val activityCount: Int,
    val activeDurationMs: Long,
    val previousActiveDurationMs: Long?,
    val topCategory: String? = null,
)

data class HabitatObjectUi(
    val id: String,
    val label: String,
    val kind: String,
    val slot: Int,
    val layer: Int,
    val description: String? = null,
    val acquiredAt: Long = 0,
    val aireNote: String? = null,
    val favorite: Boolean = false,
    val displayState: String = "DISPLAYED",
    val containerKey: String = "DISPLAY_RACK",
    val visible: Boolean = true,
    val sourceTitle: String? = null,
    val sourceStatus: String? = null,
    val sourceAppId: String? = null,
    val sourceObjectType: String? = null,
    val sourceObjectId: String? = null,
    val canOpen: Boolean = false,
)

data class HabitatMaintenanceUi(
    val openCount: Int = 0,
    val verificationCount: Int = 0,
)

data class HabitatRuntimeUi(
    val runningCount: Int = 0,
    val latestFailureId: String? = null,
    val latestFailureTitle: String? = null,
    val latestFailureReason: String? = null,
    val latestFailureAt: Long? = null,
)

private val hm = SimpleDateFormat("HH:mm", Locale.getDefault())

@Composable
fun HabitatScreen(
    traces: List<TraceUi>,
    activitySummaries: List<HabitatActivitySummaryUi> = emptyList(),
    roomObjects: List<HabitatObjectUi> = emptyList(),
    compactObjectLabels: Boolean = false,
    maintenance: HabitatMaintenanceUi = HabitatMaintenanceUi(),
    autonomousStatus: String? = null,
    onOpenObject: (HabitatObjectUi) -> Unit = {},
    onOpenTrace: (String) -> Unit,
    onOpenJournal: () -> Unit,
    onOpenDaddyHome: () -> Unit,
    onOpenVault: () -> Unit,
    vaultLabel: String,
    onBack: (() -> Unit)?,
    statusInset: Dp,
    bottomInset: Dp,
    runtime: HabitatRuntimeUi = HabitatRuntimeUi(),
    onOpenRuntimeFailure: (String) -> Unit = {},
    onOpenAutonomousActivity: (() -> Unit)? = null,
    onOpenMaintenance: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    taskCount: Int = 0,
    taskTitles: List<String> = emptyList(),
    onTasks: (() -> Unit)? = null,
    onCollect: (() -> Unit)? = null,
    wakeNotesContent: @Composable () -> Unit = {},
) {
    val day = Infoset.palette
    val t = Infoset.type
    val benchObjectLimit = if (LocalDensity.current.fontScale <= 1.4f &&
        LocalConfiguration.current.screenWidthDp >= 240) 2 else 0
    val workbench = roomObjects.filter { it.visible && it.containerKey == "WORKBENCH" }.sortedBy { it.slot }
    val list = rememberLazyListState()
    val chrome = LocalHabitatNight.current
    // The restored list has no measured items for the first composition of a back transition.
    val measured by remember(list) { derivedStateOf { list.layoutInfo.visibleItemsInfo.isNotEmpty() } }
    // The bottom rail crosses the stairs a full viewport before the header changes floors.
    val railOnDarkFloor by remember(list) {
        derivedStateOf {
            val layout = list.layoutInfo
            val stairs = layout.visibleItemsInfo.firstOrNull { it.key == "stair2" }
            val centre = layout.viewportEndOffset - layout.afterContentPadding / 2
            when {
                stairs != null -> centre >= stairs.offset + stairs.size * .42f
                else -> layout.visibleItemsInfo.any { it.key == "machine" } || list.firstVisibleItemIndex > 4
            }
        }
    }
    val below = if (measured) railOnDarkFloor else chrome?.value == true
    SideEffect { if (measured) chrome?.value = below }
    // Light belongs to a floor, not to the entire scrolling viewport. The upper
    // floor must still carry dark lettering when the basement has already entered.
    SectionView(list) { viewpoint, lens ->
        Box(Modifier.fillMaxSize().then(viewpoint).drawBehind {
            val layout = list.layoutInfo
            val stairs = layout.visibleItemsInfo.firstOrNull { it.key == "stair2" }
            when {
                day.night -> drawRect(day.base)
                stairs != null -> {
                    val top = (stairs.offset - layout.viewportStartOffset).toFloat()
                    drawRect(Brush.verticalGradient(listOf(day.base, NightPalette.base),
                        top, top + stairs.size.coerceAtLeast(1)))
                }
                list.firstVisibleItemIndex > 4 || (!measured && below) -> drawRect(NightPalette.base)
                else -> drawRect(day.base)
            }
        }.paperGrain(.045f, day.night)) {
            FadingColumn(Modifier.fillMaxSize().testTag(
                "software.habitat.floors"
            ), state = list, fadeInset = statusInset, contentPadding = PaddingValues(bottom =
                40.dp + bottomInset)) {
                item(key = "head") {
                    Column(Modifier.fillMaxWidth().padding(top = statusInset)) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (onBack != null) RoundBack(onBack)
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.Bottom,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    IText("栖所", t.section, Modifier.semantics { heading() })
                                    IText("Atelier", t.script.copy(fontSize = t.script.fontSize * .72f))
                                }
                            }
                            if (onOpenSettings != null) {
                                SurfaceSettingsButton("栖所设置", onOpenSettings)
                            }
                        }
                        IText(
                            "沿工作台往下，是收藏室和机房。",
                            t.bodySmall,
                            Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                        )
                    }
                }
                item(key = "atelier") {
                    Column {
                        AtelierFloor(traces, activitySummaries, onOpenTrace, onOpenJournal,
                        onTasks, taskCount, taskTitles,
                        workbench.take(benchObjectLimit),
                        onOpenObject) { lens("atelier") }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 6.dp)) { wakeNotesContent() }
                        workbench.drop(benchObjectLimit).forEach { item ->
                            Annotation(category="工作台 · "+(item.slot+1),title=item.label,
                                sub=item.aireNote?.take(50),onClick={onOpenObject(item)})
                        }
                    }
                }
                item(key = "stair1") { Stair(day, flip = false) }
                item(key = "collection") { CollectionFloor(roomObjects, compactObjectLabels, onOpenObject, onCollect) { lens("collection") } }
                item(key = "stair2") { Stair(day, flip = true) }
                item(key = "machine") {
                    ObservationSurface {
                        MachineFloor(
                            runtime = runtime,
                            pose = { lens("machine") },
                            onOpenFailure = onOpenRuntimeFailure,
                            onOpenAutonomousActivity = onOpenAutonomousActivity,
                            autonomousStatus = autonomousStatus,
                            maintenance = maintenance,
                            onOpenMaintenance = onOpenMaintenance,
                            onOpen = onOpenDaddyHome,
                        )
                    }
                }
                item(key = "vault") { ObservationSurface { VaultOutline(vaultLabel, onOpenVault) } }
            }
        }
    }
}

/** Section hatching used where the drawing cuts through a slab or a wall. */
fun DrawScope.hatch(area: Rect, color: Color, step: Float = 5.dp.toPx()) {
    clipRect(area.left, area.top, area.right, area.bottom) {
        var x = area.left - area.height
        while (x < area.right) {
            drawLine(color, Offset(x, area.bottom), Offset(x + area.height, area.top), .7.dp.toPx())
            x += step
        }
    }
    drawRect(color, area.topLeft, area.size, style = Stroke(.9.dp.toPx()))
}

@Composable
private fun FloorLabel(no: String, name: String, en: String, modifier: Modifier = Modifier) {
    val p = Infoset.palette
    val t = Infoset.type
    Row(
        modifier.padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IText(no, t.number, color = p.accent)
        IText(name, t.title, Modifier.semantics { heading() })
        Mono(en, micro = true)
    }
}

@Composable
internal fun AtelierFloor(
    traces: List<TraceUi>,
    activitySummaries: List<HabitatActivitySummaryUi>,
    onOpen: (String) -> Unit,
    onJournal: () -> Unit,
    tasks: (() -> Unit)? = null,
    taskCount: Int = 0,
    taskTitles: List<String> = emptyList(),
    benchObjects: List<HabitatObjectUi> = emptyList(),
    onObject: (HabitatObjectUi) -> Unit = {},
    pose: () -> SectionPose = { SectionPose.Rest },
) {
    val mesh = remember { Path() }
    val p = Infoset.palette
    val t = Infoset.type
    val rich = !Infoset.env.lowGpu && !Infoset.env.thermalSevere
    var studying by rememberSaveable { mutableStateOf(false) }
    if (studying && tasks != null) DeskView(taskTitles, taskCount, { studying = false }) {
        studying = false
        tasks()
    }
    val skyTime = rememberDaylight()
    val clock by rememberAmbientSeconds(0f, paused = !rich)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Pin paper edges to the lamp and glass drawn in the same coordinate space.
        val objectInset = maxWidth * .08f
        val lampEnd = maxWidth * .24f + 44.dp
        val glassInset = maxWidth * .28f + 6.dp
        val room = (maxWidth - lampEnd - glassInset + 4.dp).coerceAtLeast(0.dp)
        val papers = if (LocalDensity.current.fontScale > 1.4f) 0 else (room / 52.dp).toInt().coerceIn(0, 3)
        Column(Modifier.fillMaxWidth().padding(top = 18.dp)) {
            FloorLabel("L1", "工作室", "ATELIER · 正在做的事")
            Box(Modifier.fillMaxWidth().height(250.dp)) {
                Ornament(Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    if (rich && w >= 240.dp.toPx()) {
                        SectionRoom(this, p, pose(), mesh).atelier(skyTime, clock)
                        return@Ornament
                    }
                    val wall = 18.dp.toPx()
                    val slab = 14.dp.toPx()
                    // roof line and walls (cut)
                    val roof = Path().apply {
                        moveTo(wall * .2f, 34.dp.toPx())
                        lineTo(w / 2, 6.dp.toPx())
                        lineTo(w - wall * .2f, 34.dp.toPx())
                    }
                    drawPath(roof, p.line2, style = Stroke(1.2.dp.toPx()))
                    hatch(Rect(10.dp.toPx(), 34.dp.toPx(), 10.dp.toPx() + wall * .6f, h - slab), p.line)
                    hatch(Rect(w - 10.dp.toPx() - wall * .6f, 34.dp.toPx(), w - 10.dp.toPx(), h - slab), p.line)
                    hatch(Rect(0f, h - slab, w, h), p.line)
                    // window with the life-surface sky, the moon fragment outside
                    val win = Rect(w * .54f, 39.dp.toPx(), w * .92f, 162.dp.toPx())
                    observatoryWindow(win, h - slab - 58.dp.toPx(), skyTime, clock, rich)
                    drawRect(p.line2, win.topLeft, win.size, style = Stroke(1.dp.toPx()))
                    drawLine(p.line2, Offset(win.center.x, win.top), Offset(win.center.x, win.bottom), .75.dp.toPx())
                    drawLine(p.line2, Offset(win.left, win.center.y), Offset(win.right, win.center.y), .75.dp.toPx())
                    // desk
                    val deskY = h - slab - 58.dp.toPx()
                    drawRect(p.ink.copy(alpha = .78f), Offset(w * .16f, deskY), Size(w * .68f, 3.dp.toPx()))
                    drawLine(p.ink.copy(alpha = .6f), Offset(w * .2f, deskY), Offset(w * .2f, h - slab), 1.4.dp.toPx())
                    drawLine(p.ink.copy(alpha = .6f), Offset(w * .8f, deskY), Offset(w * .8f, h - slab), 1.4.dp.toPx())
                    // lamp (an Aire light: it breathes a little)
                    val lampX = w * .24f
                    drawLine(p.ink.copy(alpha = .6f), Offset(lampX, deskY), Offset(
                        lampX + 10.dp.toPx(),
                        deskY - 46.dp.toPx()
                    ), 1.2.dp.toPx())
                    drawLine(
                        p.ink.copy(alpha = .6f),
                        Offset(lampX + 10.dp.toPx(), deskY - 46.dp.toPx()),
                        Offset(lampX + 30.dp.toPx(), deskY - 40.dp.toPx()),
                        1.2.dp.toPx()
                    )
                    val bulb = Offset(lampX + 31.dp.toPx(), deskY - 36.dp.toPx())
                    halo(bulb, 46.dp.toPx(), p.gold.copy(alpha = .30f + .05f * kotlin.math.sin(clock * TAU / 6f)))
                    drawCircle(p.gold, 2.6.dp.toPx(), bulb)
                    // a glass of water and a fold of paper (lived-in)
                    drawRect(
                        p.line2.copy(alpha = .5f),
                        Offset(w * .72f, deskY - 16.dp.toPx()),
                        Size(8.dp.toPx(), 16.dp.toPx()),
                        style = Stroke(.8.dp.toPx())
                    )
                    drawRect(
                        p.accent.copy(alpha = .18f),
                        Offset(w * .72f, deskY - 8.dp.toPx()),
                        Size(8.dp.toPx(), 8.dp.toPx())
                    )
                    // Aire's light point, at the desk
                    halo(Offset(w * .5f, deskY - 22.dp.toPx()), 20.dp.toPx(), p.glow, .9f)
                    fourStar(
                        Offset(w * .5f, deskY - 22.dp.toPx()),
                        6.dp.toPx(),
                        Color.White,
                        1f,
                        glow = p.gold.copy(alpha = .6f)
                    )
                }
                if (tasks != null) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp)
                    .fillMaxWidth(.68f).height(58.dp).testTag("habitat.desk.open")
                    .semantics { contentDescription = "查看桌面，待办 $taskCount 项" }
                    .clickable(role = Role.Button) { studying = true })
                // The real collection links are physical desk objects, not ornamental
                // placeholders. Rest of the objects remain discoverable in the ledger.
                benchObjects.take(2).forEachIndexed { index, item ->
                    val source = remember(item.id) { MutableInteractionSource() }
                    val pressed by source.collectIsPressedAsState()
                    val focused by source.collectIsFocusedAsState()
                    Box(Modifier.align(if (index == 0) Alignment.BottomStart else Alignment.BottomEnd)
                        .padding(bottom = 68.dp, start = objectInset, end = objectInset)
                        .size(54.dp, 50.dp)
                        .testTag("habitat.workbench." + item.id)
                        .focusRing(focused, RoundedCornerShape(4.dp))
                        .semantics { contentDescription = item.label }
                        .clickable(source, indication = null, role = Role.Button) { onObject(item) }
                        .drawBehind {
                            val plate = Rect(size.width*.06f, 2.dp.toPx(), size.width*.94f, size.height*.78f)
                            drawOval(Color.Black.copy(.26f), Offset(plate.left, plate.bottom-2.dp.toPx()),
                                Size(plate.width,8.dp.toPx()))
                            drawRoundRect(Brush.linearGradient(listOf(p.paper, lerp(p.paper,p.steel,.22f)),
                                plate.topLeft, plate.bottomRight), plate.topLeft, plate.size,
                                androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                            if (pressed || focused) objectCaustic(plate, rich)
                        }, contentAlignment = Alignment.Center) {
                        IText(item.sourceTitle ?: item.label, t.micro.copy(color=p.ink),
                            Modifier.padding(horizontal=5.dp).padding(bottom=5.dp), maxLines=2)
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .absolutePadding(left = lampEnd, right = glassInset, bottom = 72.dp)
                        .testTag("software.habitat.desk"),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                ) {
                    if (traces.isEmpty()) {
                        IText("桌上暂时是空的", t.bodySmall.copy(color = p.ink3))
                    } else {
                        traces.take(papers).forEachIndexed { i, tr ->
                            DeskPaper(tr, i, Modifier.width(48.dp)) { onOpen(tr.id) }
                        }
                    }
                }
            }
            // ledger under the floor: real period summaries + the rest of today's traces
            Column(
                Modifier
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 22.dp, vertical = 12.dp)
                    .testTag("software.habitat.activity-summary"),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (activitySummaries.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IText("活动统计", t.bodySmall.copy(color = p.ink2), Modifier.weight(1f))
                        Mono("ACTIVE TIME · COMPLETED", micro = true)
                    }
                    activitySummaries.forEach { summary ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Mono(summary.label, micro = true, color = p.accent)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                IText(
                                    "${summary.activityCount} 项 · ${formatActivityDuration(summary.activeDurationMs)}",
                                    t.bodySmall.copy(color = p.ink),
                                )
                                Mono(
                                    buildString {
                                        summary.previousActiveDurationMs?.let {
                                            append(activityDeltaLabel(summary.activeDurationMs, it))
                                        }
                                        summary.topCategory?.let {
                                            if (isNotEmpty()) append(" · ")
                                            append("最多：").append(it)
                                        }
                                    },
                                    micro = true,
                                )
                            }
                        }
                    }
                }
                traces.drop(papers).take(8 - papers).forEachIndexed { i, tr ->
                    Annotation(
                        String.format("%02d", i + papers + 1),
                        tr.category,
                        tr.title,
                        hm.format(Date(tr.at)) + if (tr.running) " · 进行中" else "",
                        onClick = { onOpen(tr.id) }
                    )
                }
                QuietAction("活动账本 · 全部痕迹", onJournal)
            }
        }
    }
}

@Composable
private fun DeskPaper(tr: TraceUi, i: Int, modifier: Modifier, onClick: () -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val tilt = listOf(-4f, 2.5f, -1.5f)[i % 3]
    Column(
        modifier
            .height(48.dp)
            .testTag("software.habitat.paper.$i")
            .semantics { contentDescription = tr.category + " · " + tr.title + " · " + hm.format(Date(tr.at)) }
            .pressSink(source)
            .focusRing(focused, RoundedCornerShape(3.dp))
            .graphicsTilt(tilt)
            .thickSheet(RoundedCornerShape(3.dp), p, elevation = 4.dp)
            .clickable(source, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        IText(
            tr.title,
            t.bodySmall.copy(
                color = if (tr.running) p.accent else p.ink,
                fontSize = t.bodySmall.fontSize * .78f,
                lineHeight = t.bodySmall.fontSize * 1.05f,
            ),
            maxLines = 2,
        )
    }
}

private fun formatActivityDuration(durationMs: Long): String {
    val safe = durationMs.coerceAtLeast(0)
    if (safe == 0L) return "0 分钟"
    if (safe < 60_000L) return "<1 分钟"
    val totalMinutes = safe / 60_000L
    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return when {
        hours == 0L -> "$minutes 分钟"
        minutes == 0L -> "$hours 小时"
        else -> "$hours 小时 $minutes 分钟"
    }
}

private fun activityDeltaLabel(current: Long, previous: Long): String {
    val delta = current.coerceAtLeast(0) - previous.coerceAtLeast(0)
    return when {
        delta > 0 -> "较上期 +${formatActivityDuration(delta)}"
        delta < 0 -> "较上期 −${formatActivityDuration(-delta)}"
        else -> "较上期 持平"
    }
}

private fun Modifier.graphicsTilt(deg: Float) = this.graphicsLayer { rotationZ = deg }

@Composable
private fun Stair(p: InfosetPalette, flip: Boolean) {
    Ornament(Modifier.fillMaxWidth().height(56.dp)) {
        val w = size.width
        val steps = 7
        val direction = if (flip) -1 else 1
        val run = 10.dp.toPx()
        val x0 = w * .5f - direction * steps * run * .5f
        val edge = if (flip) NightPalette.ice else p.ice
        for (i in 0 until steps) {
            val y = i * size.height / steps
            val x = x0 + direction * i * run
            val tint = lerp(p.line2, edge, i.toFloat()/steps)
            val tread = Offset(x, y + 2.dp.toPx())
            val tip = tread + Offset(direction * run, 0f)
            val back = Offset(-direction * 8.dp.toPx(), -2.dp.toPx())
            val top = Path().apply {
                moveTo(tread.x, tread.y)
                lineTo(tip.x, tip.y)
                lineTo(tip.x + back.x, tip.y + back.y)
                lineTo(tread.x + back.x, tread.y + back.y)
                close()
            }
            drawPath(top, tint.copy(.48f))
            drawLine(tint, tread, tip, 1.25.dp.toPx())
            drawLine(tint.copy(.53f), tip, tip + Offset(0f, size.height/steps), .9.dp.toPx())
        }
        drawLine(p.line, Offset(18.dp.toPx(), 0f), Offset(18.dp.toPx(), size.height), .75.dp.toPx())
        drawLine(p.line, Offset(w - 18.dp.toPx(), 0f), Offset(w - 18.dp.toPx(), size.height), .75.dp.toPx())
    }
}

@Composable
private fun CollectionFloor(
    objects: List<HabitatObjectUi>,
    compactLabels: Boolean,
    onOpen: (HabitatObjectUi) -> Unit,
    onCollect: (() -> Unit)?,
    pose: () -> SectionPose,
) {
    val mesh = remember { Path() }
    val rich = !Infoset.env.lowGpu && !Infoset.env.thermalSevere
    val p = Infoset.palette
    val t = Infoset.type
    val displayed = remember(objects) {
        objects.filter {
            it.visible && it.displayState == "DISPLAYED" &&
                it.containerKey == "DISPLAY_RACK" && it.slot in 0 until 12
        }
    }
    val bySlot = remember(displayed) { displayed.associateBy { it.slot } }
    val recent = remember(objects) { objects.sortedByDescending { it.acquiredAt }.take(3) }
    val tucked = remember(objects) {
        objects.filterNot { it in displayed || (it.visible && it.containerKey=="WORKBENCH") }.sortedByDescending { it.favorite }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FloorLabel("B0", "收藏室", "COLLECTION · 带回来的东西", Modifier.weight(1f))
            if (onCollect != null) IconButton(onClick = onCollect,
                modifier = Modifier.padding(end = 14.dp).testTag("habitat.collection.add")) {
                Icon(HugeIcons.Bookshelf01, "添加物件", tint = p.ink)
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(190.dp)
                .testTag("software.habitat.collection"),
        ) {
            Ornament(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val slab = 14.dp.toPx()
                val cab = Rect(w * .12f, 16.dp.toPx(), w * .88f, h - slab - 10.dp.toPx())
                if (rich && w >= 240.dp.toPx()) {
                    SectionRoom(this, p, pose(), mesh).cabinet(cab, bySlot)
                } else {
                    hatch(Rect(10.dp.toPx(), 0f, 21.dp.toPx(), h - slab), p.line)
                    hatch(Rect(w - 21.dp.toPx(), 0f, w - 10.dp.toPx(), h - slab), p.line)
                    hatch(Rect(0f, h - slab, w, h), p.line)
                    drawRect(p.paper, cab.topLeft, cab.size)
                    for (r in 1..2) {
                        drawLine(p.line2, Offset(cab.left, cab.top + cab.height * r / 3), Offset(
                            cab.right,
                            cab.top + cab.height * r / 3
                        ), 1.dp.toPx())
                    }
                    for (column in 1..3) {
                        drawLine(
                            p.line,
                            Offset(cab.left + cab.width * column / 4, cab.top),
                            Offset(cab.left + cab.width * column / 4, cab.bottom),
                            .75.dp.toPx()
                        )
                    }
                    drawRect(p.line2, cab.topLeft, cab.size, style = Stroke(1.dp.toPx()))
                }
                for (row in 0..2) {
                    for (column in 0..3) {
                        val slot = row * 4 + column
                        if (bySlot[slot] != null) continue
                        val cx = cab.left + cab.width * (column + .5f) / 4
                        val by = cab.top + cab.height * (row + 1) / 3 - 4.dp.toPx()
                        drawLine(
                            p.line2.copy(alpha = .5f),
                            Offset(cx - 12.dp.toPx(), by),
                            Offset(cx + 12.dp.toPx(), by),
                            .8.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())),
                        )
                    }
                }
            }
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(.76f)
                    .padding(top = 16.dp),
            ) {
                repeat(3) { row ->
                    Row(Modifier.fillMaxWidth().height(50.dp)) {
                        repeat(4) { column ->
                            val slot = row * 4 + column
                            val item = bySlot[slot]
                            val interaction = remember(slot) { MutableInteractionSource() }
                            val active by interaction.collectIsPressedAsState()
                            val focused by interaction.collectIsFocusedAsState()
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .then(
                                        if (item != null) {
                                            Modifier.clickable(interaction, indication = null, role = Role.Button) { onOpen(item) }
                                                .drawBehind {
                                                    if (active || focused) objectCaustic(
                                                        Rect(3.dp.toPx(), 3.dp.toPx(),
                                                            size.width-3.dp.toPx(), size.height-3.dp.toPx()), rich)
                                                }
                                        } else {
                                            Modifier
                                        }
                                    )
                                    .padding(horizontal = 3.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item != null) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Mono(
                                            item.kind.take(if (compactLabels) 5 else 9),
                                            micro = true,
                                            color = if (item.canOpen) p.accent else p.ink3,
                                        )
                                        IText(
                                            item.sourceTitle ?: item.label,
                                            t.micro.copy(color = p.ink),
                                            maxLines = if (compactLabels) 1 else 2,
                                        )
                                        item.sourceStatus?.let { status ->
                                            Mono(status, micro = true, color = p.ink3)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        IText(
            if (objects.isEmpty()) {
                "陈列格还空着。Aire 从聊天、游戏和外出带回来的东西会放在这里，由 Aire 决定摆什么。"
            } else {
                "收藏室里有 Aire 自己留下的 " + objects.size + " 件东西；这里只保存收藏关系和稳定引用，正文始终回原 App。"
            },
            t.bodySmall,
            Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
        )
        if (recent.isNotEmpty()) {
            Mono("RECENT · 最近带回来", micro = true, color = p.ink3)
            recent.forEach { item ->
                Annotation(
                    category = (if (item.favorite) "★ " else "") + collectionContainerLabel(item.containerKey),
                    title = item.sourceTitle ?: item.label,
                    sub = listOfNotNull(item.sourceStatus, item.aireNote?.take(42)).joinToString(" · ").ifBlank { null },
                    onClick = { onOpen(item) },
                )
            }
        }
        if (tucked.isNotEmpty()) {
            Mono("STORAGE · 收纳与归档", micro = true, color = p.ink3)
            var shown by rememberSaveable { mutableIntStateOf(6) }
            tucked.take(shown).forEach { item ->
                Annotation(
                    category = collectionContainerLabel(item.containerKey),
                    title = item.sourceTitle ?: item.label,
                    sub = item.sourceStatus ?: item.displayState,
                    onClick = { onOpen(item) },
                )
            }
            if(tucked.size>shown) QuietAction("再看 ${minOf(6,tucked.size-shown)} 件", onClick={shown+=6})
        }
    }
}

/** A narrow dispersed reflection on the active material, never on surrounding objects. */
private fun DrawScope.objectCaustic(area: Rect, rich: Boolean) {
    if (area.width <= 0f || area.height <= 0f) return
    val silver = Color(0xffe8edf4)
    val path = Path().apply {
        moveTo(area.left, area.top + area.height*.20f)
        quadraticTo(area.center.x, area.top-area.height*.15f, area.right, area.top+area.height*.43f)
        quadraticTo(area.center.x, area.top+area.height*.20f, area.left, area.top+area.height*.54f)
        close()
    }
    if (rich) {
        drawPath(path, Brush.linearGradient(listOf(
            Color(0x9869A6B5), Color(0xC8D4C181), Color(0xBB958CA9), Color(0x88F0EBDB)),
            area.topLeft, area.bottomRight))
    } else drawPath(path, silver.copy(.35f))
    drawLine(silver.copy(.76f), area.topLeft, area.topRight, .7.dp.toPx())
}

private fun collectionContainerLabel(key: String): String = when (key) {
    "DISPLAY_RACK" -> "展示架"
    "DRAWER" -> "抽屉"
    "CABINET" -> "柜子"
    "WORKBENCH" -> "工作台"
    "ARCHIVE" -> "归档"
    else -> key
}

@Composable
private fun MachineFloor(
    runtime: HabitatRuntimeUi,
    pose: () -> SectionPose,
    onOpenFailure: (String) -> Unit,
    onOpenAutonomousActivity: (() -> Unit)?,
    autonomousStatus: String?,
    maintenance: HabitatMaintenanceUi,
    onOpenMaintenance: (() -> Unit)?,
    onOpen: () -> Unit,
) {
    val mesh = remember { Path() }
    val rich = !Infoset.env.lowGpu && !Infoset.env.thermalSevere
    val p = Infoset.palette
    val t = Infoset.type
    val clock by rememberAmbientSeconds(0f, paused =
        runtime.runningCount == 0 || Infoset.env.lowGpu || Infoset.env.thermalSevere)
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(Modifier.fillMaxWidth().background(p.base).padding(top = 18.dp)) {
        FloorLabel("B1", "机房", "MACHINE ROOM · DADDY HOME")
        Box(Modifier.fillMaxWidth().height(230.dp)) {
            Ornament(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val slab = 14.dp.toPx()
                hatch(Rect(10.dp.toPx(), 0f, 21.dp.toPx(), h - slab), p.line)
                hatch(Rect(w - 21.dp.toPx(), 0f, w - 10.dp.toPx(), h - slab), p.line)
                hatch(Rect(0f, h - slab, w, h), p.line)
                val model = if (rich && w >= 240.dp.toPx()) SectionRoom(this, p, pose(), mesh) else null
                model?.shell(0f)
                // blueprint grid
                var gx = 24.dp.toPx()
                while (gx <
                    w - 24.dp.toPx()) {
                    drawLine(p.lineFaint, Offset(gx, 0f), Offset(gx, h - slab), .6.dp.toPx())
                    gx +=
                        16.dp.toPx()
                }
                var gy = 8.dp.toPx()
                while (gy <
                    h - slab) {
                    drawLine(p.lineFaint, Offset(24.dp.toPx(), gy), Offset(w - 24.dp.toPx(), gy), .6.dp.toPx())
                    gy +=
                        16.dp.toPx()
                }
                // one rack light per active task, up to the available lamps
                for (k in 0..2) {
                    val rx = w * (.12f + k * .11f)
                    val rack = Rect(rx, 30.dp.toPx(), rx + 30.dp.toPx(), h - slab - 4.dp.toPx())
                    if (model == null) drawRect(p.paper, rack.topLeft, rack.size)
                    else model.solid(rack, 0f, 36.dp.toPx(), p.paper)
                    drawRect(p.line2, rack.topLeft, rack.size, style = Stroke(.9.dp.toPx()))
                    for (j in 0 until 9) {
                        val y = rack.top + 10.dp.toPx() + j * 16.dp.toPx()
                        if (y > rack.bottom - 6.dp.toPx()) break
                        drawLine(
                            p.line,
                            Offset(rack.left + 4.dp.toPx(), y),
                            Offset(rack.right - 4.dp.toPx(), y),
                            .7.dp.toPx()
                        )
                        val on = j * 3 + k < runtime.runningCount
                        drawCircle(if (on) p.accent else p.line, 1.4.dp.toPx(), Offset(
                            rack.right - 7.dp.toPx(),
                            y - 5.dp.toPx()
                        ))
                    }
                }
                if (runtime.runningCount > 0) {
                    for (i in 0 until minOf(6, runtime.runningCount)) {
                        val start = Offset(w * (.12f + i % 3 * .11f) + 23.dp.toPx(), (35f + i / 3 * 16f).dp.toPx())
                        val end = Offset(w * .71f, h * .5f)
                        val phase = (clock * .24f + .34f * i) % 1f
                        val tip = mix(start.x, end.x, phase)
                        val bend = sin(phase * TAU * .5f) * 24.dp.toPx()
                        val ray = Offset(tip, mix(start.y, end.y, phase) - bend)
                        halo(ray, 10.dp.toPx(), p.glow, .46f)
                        fourStar(ray, 3.2.dp.toPx(), p.ice)
                    }
                }
                // the heavy door (metal, riveted), Daddy Home behind it
                val door = Rect(w * .56f, 28.dp.toPx(), w * .86f, h - slab)
                model?.solid(door, 0f, 45.dp.toPx(), p.abyss)
                drawRect(
                    Brush.horizontalGradient(
                        listOf(p.steel.copy(.51f), p.abyss.copy(.45f), p.steel.copy(.7f),
                            p.silver.copy(.52f), p.steel.copy(.67f), p.abyss.copy(.72f)),
                        door.left, door.right
                    ),
                    door.topLeft,
                    door.size
                )
                drawRect(p.line2, door.topLeft, door.size, style = Stroke(1.2.dp.toPx()))
                for (j in 0..5) {
                    drawCircle(p.silver.copy(alpha = .8f), 1.3.dp.toPx(), Offset(
                        door.left + 6.dp.toPx(),
                        door.top + 12.dp.toPx() + j * (door.height - 24.dp.toPx()) / 5
                    ))
                    drawCircle(p.silver.copy(alpha = .8f), 1.3.dp.toPx(), Offset(
                        door.right - 6.dp.toPx(),
                        door.top + 12.dp.toPx() + j * (door.height - 24.dp.toPx()) / 5
                    ))
                }
                val wheel = Offset(door.center.x, door.center.y - 6.dp.toPx())
                if (model != null) {
                    val margin = 10.dp.toPx()
                    val inset = Rect(door.left + margin, door.top + margin, door.right - margin, door.bottom - margin)
                    drawRect(Brush.linearGradient(listOf(p.abyss.copy(.86f), p.steel.copy(.24f), p.abyss.copy(.80f)),
                        inset.topLeft, inset.bottomRight), inset.topLeft, inset.size)
                    drawRect(p.ice.copy(.28f), inset.topLeft, inset.size, style = Stroke(.78.dp.toPx()))
                    for (i in 0..11) {
                        val theta = TAU * i / 12f
                        drawLine(p.silver.copy(.76f), wheel.polar(21.dp.toPx(), theta),
                            wheel.polar((if (i%3==0) 26 else 23).dp.toPx(), theta), .79.dp.toPx())
                    }
                    drawCircle(Brush.radialGradient(listOf(p.abyss, p.steel, p.silver, p.abyss),
                        wheel, 19.dp.toPx()), 19.dp.toPx(), wheel)
                }
                drawCircle(p.gold.copy(alpha = .85f), 14.dp.toPx(), wheel, style = Stroke(1.4.dp.toPx()))
                for (s in 0 until 4) {
                    val a = s * TAU / 4 + clock * .05f
                    drawLine(p.gold.copy(alpha = .85f), wheel, wheel.polar(14.dp.toPx(), a), 1.1.dp.toPx())
                }
                halo(Offset(door.center.x, door.bottom), 50.dp.toPx(), p.accent.copy(alpha = .35f))
            }
            Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 14.dp)) {
                Spacer(Modifier.weight(.56f))
                Box(Modifier.weight(.30f).height(188.dp).testTag("habitat.machine.door")
                    .pressSink(source).focusRing(focused, RoundedCornerShape(5.dp))
                    .semantics { contentDescription = "推开门 · Daddy Home" }
                    .clickable(source, indication = null, role = Role.Button, onClick = onOpen)) {
                    IText("推开门", t.action, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                        .hairlineGlass(RoundedCornerShape(50), p, elevation = 0.dp)
                        .padding(horizontal = 10.dp, vertical = 6.dp))
                }
                Spacer(Modifier.weight(.14f))
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 8.dp)
                .testTag("software.habitat.runtime"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Mono(
                if (runtime.runningCount > 0) "RUNTIME · ${runtime.runningCount} 项进行中" else "RUNTIME · 当前空闲",
                micro = true,
                color = if (runtime.runningCount > 0) p.accent else p.ink3,
            )
            val failureId = runtime.latestFailureId
            if (failureId != null) {
                QuietAction(
                    "最近故障 · " + runtime.latestFailureTitle.orEmpty(),
                    { onOpenFailure(failureId) },
                    color = p.signal,
                )
                runtime.latestFailureReason?.takeIf { it.isNotBlank() }?.let {
                    IText(it.take(180), t.bodySmall.copy(color = p.ink2), maxLines = 3)
                }
                runtime.latestFailureAt?.let {
                    Mono("FAILED · " + hm.format(Date(it)), micro = true, color = p.signal)
                }
            } else {
                IText("最近两天没有失败活动。", t.bodySmall.copy(color = p.ink2))
            }
            if (onOpenMaintenance != null) {
                QuietAction(
                    "电闸日志 · 待处理 " + maintenance.openCount + " · 待复核 " + maintenance.verificationCount,
                    onOpenMaintenance,
                    color = if (maintenance.openCount + maintenance.verificationCount > 0) p.signal else p.ink2,
                )
            }
            autonomousStatus?.let { status ->
                Mono("AUTONOMOUS · " + status, micro = true, color = p.ink2)
            }
            if (onOpenAutonomousActivity != null) {
                QuietAction("自主活动设置", onOpenAutonomousActivity, color = p.ink2)
            }
            IText("身份、授权与运行记录都在这扇门后面。", t.bodySmall)
        }
    }
}

@Composable
private fun VaultOutline(label: String, onOpen: () -> Unit) {
    val p = Infoset.palette
    val t = Infoset.type
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    Column(
        Modifier.fillMaxWidth().background(p.base).padding(top = 10.dp, bottom = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .width(220.dp)
                .height(120.dp)
                .drawBehind {
                    val r = Rect(0f, 0f, size.width, size.height)
                    drawRect(
                        p.gold.copy(alpha = .55f),
                        r.topLeft,
                        r.size,
                        style = Stroke(
                            1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx()))
                        )
                    )
                    surveyCorners(r, p.gold.copy(alpha = .8f))
                    // embossed ◈
                    val c = r.center
                    val g = 16.dp.toPx()
                    drawPath(Path().apply {
                        moveTo(c.x, c.y - g)
                        lineTo(c.x + g, c.y)
                        lineTo(c.x, c.y + g)
                        lineTo(c.x - g, c.y)
                        close()
                    }, p.gold.copy(alpha = .8f), style = Stroke(1.2.dp.toPx()))
                    drawCircle(p.gold.copy(alpha = .8f), 3.dp.toPx(), c)
                }
        )
        Spacer(Modifier.height(14.dp))
        Box(
            Modifier
                .pressSink(source)
                .focusRing(focused, RoundedCornerShape(50))
                .clip(RoundedCornerShape(50))
                .clickable(source, indication = null, role = Role.Button, onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) { IText(label, t.action.copy(color = p.gold)) }
        Mono("◈ 受保护 · 正文封存", micro = true, color = p.gold)
    }
}
