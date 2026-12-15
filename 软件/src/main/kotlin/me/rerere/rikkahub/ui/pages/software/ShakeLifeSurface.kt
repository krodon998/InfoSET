package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.LocalTime
import kotlin.math.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.data.repository.LifeRandomDrawResult
import me.rerere.rikkahub.data.repository.LifeRandomRepository
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import org.koin.compose.koinInject

private enum class Tray {
    None,
    Pools,
    History,
}

private fun skyFor(id: String) =
    when (id) {
        LifeRandomPoolIds.ADULT -> SkyEvent.Eclipse
        LifeRandomPoolIds.REWARDS -> SkyEvent.Shower
        LifeRandomPoolIds.NOTES -> SkyEvent.Aurora
        else -> SkyEvent.Pair
    }

@Composable
internal fun ShakeLifeSurface(
    onDismiss: () -> Unit,
    onImport: () -> Unit,
    repository: LifeRandomRepository = koinInject(),
) {
    val scope = rememberCoroutineScope()
    val pools by
        remember(repository) { repository.observePools() }.collectAsState(initial = emptyList())
    val history by
        remember(repository) { repository.observeHistory(12) }.collectAsState(initial = emptyList())
    var choices by remember { mutableStateOf<Set<String>?>(null) }
    val selected =
        remember(pools, choices) {
            pools.filter { choices?.contains(it.poolId) ?: !it.adultOnly }.map { it.poolId }.toSet()
        }
    var result by remember { mutableStateOf<LifeRandomDrawResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tray by remember { mutableStateOf(Tray.None) }
    var sky by remember { mutableStateOf<SkyEvent?>(null) }
    var busy by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val quiet = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val haptic = LocalHapticFeedback.current
    val hour = remember { mutableFloatStateOf(LocalTime.now().toSecondOfDay() / 3600f) }
    val flight = remember { Animatable(0f) }
    val reveal = remember { Animatable(0f) }
    val scroll = rememberScrollState()
    var resetHour by remember { mutableFloatStateOf(hour.floatValue) }
    LaunchedEffect(repository) {
        try {
            repository.ensureBuiltinPools()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "观测池暂时无法载入"
        }
    }
    fun runObservation(forward: Boolean, historyId: String? = null) {
        if (busy || saving || (historyId == null && selected.isEmpty())) return
        val previous = result?.draw?.sourceObjectId
        val eligible = selected
        busy = true
        error = null
        tray = Tray.None
        scope.launch {
            try {
                // Reading a previous observation never rolls a second prize.
                val snapshot = historyId?.let { repository.readDraw(it) }
                val pool =
                    if (snapshot == null) repository.chooseSkyPool(eligible, previous)
                    else snapshot.poolIds.firstOrNull().orEmpty()
                val target = skyFor(pool)
                result = null
                sky = null
                scroll.scrollTo(0)
                flight.snapTo(0f)
                reveal.snapTo(0f)
                val start = hour.floatValue
                resetHour = start
                val end = directedTarget(start, target.hour, forward)
                if (snapshot == null && !quiet) {
                    flight.animateTo(
                        1f,
                        tween(1670, easing = CubicBezierEasing(.27f, .06f, .14f, 1f)),
                    ) {
                        hour.floatValue = start + (end - start) * value
                    }
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
                // Preserve the accumulated angle. Converting to wall time here makes the
                // differentially geared inner rings jump as soon as the pointer stops.
                hour.floatValue = end
                sky = target
                reveal.animateTo(
                    1f,
                    tween(
                        if (quiet) 0 else if (snapshot == null) 1240 else 450,
                        easing = LinearEasing,
                    ),
                )
                result = snapshot ?: repository.draw(setOf(pool), previousSourceObjectId = previous)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (result == null) sky = null
                error =
                    when {
                        historyId != null -> "这次观测的原文暂时无法读取"
                        e is IllegalArgumentException -> "所选天象里还没有内容，换个池或迁入作品"
                        else -> "观测未完成，请重试"
                    }
            } finally {
                busy = false
            }
        }
    }
    fun back() {
        when {
            tray != Tray.None -> tray = Tray.None
            result != null && !busy && !saving -> {
                result = null
                sky = null
                error = null
                hour.floatValue = resetHour
                scope.launch { scroll.scrollTo(0) }
            }
            else -> onDismiss()
        }
    }
    Dialog(
        onDismissRequest = ::back,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        ObservationSurface {
            val palette = Infoset.palette
            val enabled = !busy && !saving
            val reward = result
            val ended = reward != null
            val duration = if (quiet) 0 else 520
            val settle =
                animateFloatAsState(
                    if (ended) 1f else 0f,
                    tween(duration),
                    label = "Observation handoff",
                )
            val sheet =
                Modifier.hairlineGlass(
                    CutCornerShape(topEnd = 23.dp, bottomStart = 9.dp),
                    palette,
                    .86f,
                )
            Surface(Modifier.fillMaxSize(), color = midnight, contentColor = Color.White) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = ::back) {
                            Text(
                                if (ended || tray != Tray.None) "‹  返回" else "‹  万象",
                                color = moonlight,
                            )
                        }
                        Text("天象台", letterSpacing = 3.sp, fontFamily = FontFamily.Serif)
                        TextButton(
                            onClick = {
                                tray = if (tray == Tray.History) Tray.None else Tray.History
                            },
                            enabled = enabled,
                        ) {
                            Text("历史", color = if (enabled) moonlight else moonlight.copy(.46f))
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val wide = maxWidth >= 580.dp && maxWidth > maxHeight
                        val width = maxWidth
                        val height = maxHeight
                        val span =
                            if (wide) minOf(width * .55f, height)
                            else
                                minOf(
                                    width * 1.13f,
                                    (height - 214.dp).coerceAtLeast(235.dp),
                                    510.dp,
                                )
                        val lens: @Composable () -> Unit = {
                            val edge =
                                if (wide) span
                                else span + (minOf(177.dp, span * .58f) - span) * settle.value
                            Box(
                                Modifier.fillMaxWidth().height(edge).clipToBounds().graphicsLayer {
                                    alpha = 1f - .27f * settle.value
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                TimeWheel(
                                    hour,
                                    sky,
                                    flight,
                                    reveal,
                                    quiet || tray != Tray.None,
                                    enabled && !ended && selected.isNotEmpty(),
                                ) {
                                    runObservation(it)
                                }
                            }
                        }
                        val detail: @Composable () -> Unit = {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                ClockLabel(hour)
                                Text(
                                    sky?.title
                                        ?: if (busy) "寻找天象"
                                        else if (selected.isEmpty()) "选择观测池" else "转动星盘，松手观测",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontFamily = FontFamily.Serif,
                                )
                                if (reward != null) {
                                    key(reward.draw.drawId) {
                                        var source by remember { mutableStateOf(false) }
                                        Column(
                                            Modifier.fillMaxWidth()
                                                .graphicsLayer {
                                                    alpha = settle.value
                                                    translationY =
                                                        (1f - settle.value) * 38.dp.toPx()
                                                    rotationX = (1f - settle.value) * -17f
                                                }
                                                .then(sheet)
                                                .drawWithContent {
                                                    drawContent()
                                                    val t = settle.value
                                                    if (t < 1f) {
                                                        val y = size.height * t
                                                        drawRect(
                                                            midnight,
                                                            Offset(0f, y),
                                                            androidx.compose.ui.geometry.Size(
                                                                size.width,
                                                                size.height - y,
                                                            ),
                                                        )
                                                        drawLine(
                                                            sun,
                                                            Offset(0f, y),
                                                            Offset(size.width, y),
                                                            .72.dp.toPx(),
                                                        )
                                                        fourStar(
                                                            Offset(
                                                                size.width * (.08f + .84f * t),
                                                                y,
                                                            ),
                                                            7.dp.toPx(),
                                                            sun,
                                                            glow = moonlight,
                                                        )
                                                    }
                                                }
                                                .padding(18.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Text(
                                                pools
                                                    .filter { it.poolId in reward.poolIds }
                                                    .joinToString(" · ") { it.label },
                                                color = sun,
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                            Text(
                                                reward.title,
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontFamily = FontFamily.Serif,
                                            )
                                            androidx.compose.foundation.text.selection
                                                .SelectionContainer {
                                                    Text(
                                                        reward.text,
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        lineHeight = 26.sp,
                                                    )
                                                }
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                TextButton(onClick = { source = !source }) {
                                                    Text(
                                                        if (source) "收起来源" else "来源",
                                                        color = moonlight,
                                                    )
                                                }
                                                TextButton(
                                                    enabled = enabled,
                                                    onClick = {
                                                        if (enabled) {
                                                            saving = true
                                                            scope.launch {
                                                                try {
                                                                    val draw =
                                                                        repository.setFavorite(
                                                                            reward.draw.drawId,
                                                                            !reward.draw.favorite,
                                                                        )
                                                                    if (
                                                                        result?.draw?.drawId ==
                                                                            draw.drawId
                                                                    )
                                                                        result =
                                                                            reward.copy(draw = draw)
                                                                    error = null
                                                                } catch (e: CancellationException) {
                                                                    throw e
                                                                } catch (_: Exception) {
                                                                    error = "收藏未保存，请重试"
                                                                } finally {
                                                                    saving = false
                                                                }
                                                            }
                                                        }
                                                    },
                                                ) {
                                                    Text(
                                                        if (reward.draw.favorite) "★ 已收藏"
                                                        else "☆ 收藏",
                                                        color = sun,
                                                    )
                                                }
                                            }
                                            if (source)
                                                Text(
                                                    if (reward.sourceAvailable) reward.sourcePath
                                                    else "原来源已不可用，当前为观测时的快照",
                                                    color = moonlight,
                                                    style = MaterialTheme.typography.bodySmall,
                                                )
                                        }
                                    }
                                }
                                if (error != null) {
                                    Text(
                                        error.orEmpty(),
                                        color = sun,
                                        modifier =
                                            Modifier.semantics {
                                                liveRegion = LiveRegionMode.Polite
                                            },
                                    )
                                    if (reward == null) Button(onClick = onImport) { Text("迁入作品") }
                                }
                                if (!busy && error == null) {
                                    Button(
                                        onClick = {
                                            if (selected.isEmpty()) tray = Tray.Pools
                                            else runObservation(true)
                                        },
                                        enabled = enabled,
                                        colors =
                                            ButtonDefaults.buttonColors(
                                                containerColor = moonlight,
                                                contentColor = midnight,
                                            ),
                                        modifier =
                                            Modifier.heightIn(min = 50.dp)
                                                .widthIn(min = 162.dp)
                                                .testTag("sky.observe"),
                                    ) {
                                        Text(
                                            if (selected.isEmpty()) "选择天象"
                                            else if (ended) "再看一次" else "现在观测"
                                        )
                                    }
                                }
                                if (error != null)
                                    TextButton(onClick = { error = null }) {
                                        Text("返回", color = moonlight)
                                    }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(enabled = enabled, onClick = { tray = Tray.Pools }) {
                                        Text("观测池  ·  " + selected.size, color = moonlight)
                                    }
                                    if (error == null)
                                        TextButton(enabled = enabled, onClick = onImport) {
                                            Text("迁入", color = moonlight)
                                        }
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                        if (tray == Tray.None) {
                            if (wide)
                                Row(
                                    Modifier.fillMaxSize(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.weight(1.2f)) { lens() }
                                    Box(Modifier.weight(1f).verticalScroll(scroll)) { detail() }
                                }
                            else
                                Column(
                                    Modifier.fillMaxSize().verticalScroll(scroll),
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    lens()
                                    detail()
                                }
                        } else {
                            Column(
                                Modifier.fillMaxWidth()
                                    .verticalScroll(rememberScrollState())
                                    .padding(18.dp)
                                    .then(sheet)
                                    .padding(16.dp)
                            ) {
                                Text(
                                    if (tray == Tray.Pools) "选择观测池" else "最近观测",
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                Spacer(Modifier.height(12.dp))
                                if (tray == Tray.Pools) {
                                    pools.forEach { pool ->
                                        val active = pool.poolId in selected
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable(role = Role.Checkbox) {
                                                    choices =
                                                        if (active) selected - pool.poolId
                                                        else selected + pool.poolId
                                                    error = null
                                                }
                                                .semantics {
                                                    stateDescription = if (active) "已选" else "未选"
                                                }
                                                .padding(vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(active, null)
                                            Spacer(Modifier.width(14.dp))
                                            Text(
                                                skyFor(pool.poolId).title,
                                                Modifier.weight(1f),
                                                color = if (active) sun else Color.White,
                                            )
                                            Text(
                                                if (pool.adultOnly) "私密" else pool.label,
                                                Modifier.weight(1f),
                                                color = moonlight,
                                            )
                                        }
                                    }
                                    Button(
                                        { tray = Tray.None },
                                        enabled = selected.isNotEmpty(),
                                        modifier = Modifier.align(Alignment.End),
                                    ) {
                                        Text("完成")
                                    }
                                } else {
                                    if (history.isEmpty()) Text("观测后，原文会保留在这里。", color = moonlight)
                                    history.forEach { draw ->
                                        val stamp =
                                            java.text
                                                .SimpleDateFormat(
                                                    "MM.dd  HH:mm",
                                                    java.util.Locale.getDefault(),
                                                )
                                                .format(java.util.Date(draw.drawnAt))
                                        TextButton(
                                            { runObservation(true, draw.drawId) },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(stamp, Modifier.weight(1f), color = Color.White)
                                            Text(if (draw.favorite) "★  回看" else "回看", color = sun)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ClockLabel(hour: State<Float>) {
    Text(
        skyTime(hour.value),
        color = sun,
        fontFamily = FontFamily.Monospace,
        fontSize = 20.sp,
        letterSpacing = 3.sp,
    )
}

@Composable
private fun TimeWheel(
    hour: MutableFloatState,
    sky: SkyEvent?,
    flight: Animatable<Float, AnimationVector1D>,
    reveal: Animatable<Float, AnimationVector1D>,
    quiet: Boolean,
    enabled: Boolean,
    observe: (Boolean) -> Unit,
) {
    val clock = rememberAmbientSeconds(paused = quiet)
    val haptic = LocalHapticFeedback.current
    val onRoll by rememberUpdatedState(observe)
    val turn =
        Modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            var start = 0f
            var travel = 0f
            var direction = 0f
            detectDragGestures(
                onDragStart = {
                    start = hour.floatValue
                    travel = 0f
                    direction = 0f
                },
                onDragCancel = { hour.floatValue = start },
                onDragEnd = {
                    if (abs(travel) >= 1.5f) onRoll(direction >= 0f) else hour.floatValue = start
                },
            ) { change, _ ->
                val c = Offset(size.width * .5f, size.height * .5f)
                val before = change.previousPosition - c
                val after = change.position - c
                val minRadius = minOf(size.width, size.height) * .11f
                if (minOf(before.getDistance(), after.getDistance()) >= minRadius) {
                    val delta = dialStep(atan2(before.y, before.x), atan2(after.y, after.x))
                    val old = hour.floatValue
                    travel += delta
                    if (abs(delta) > .005f) direction = delta
                    hour.floatValue = start + travel
                    if (!quiet && floor(old) != floor(hour.floatValue))
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
                change.consume()
            }
        }
    Canvas(
        Modifier.fillMaxSize()
            .testTag("sky.dial")
            .then(turn)
            .clickable(enabled = enabled, onClickLabel = "观测天象") { onRoll(true) }
            .semantics { contentDescription = sky?.title ?: "时间星盘" }
    ) {
        observatory(hour.floatValue, sky, clock.value, flight.value, reveal.value, quiet)
    }
}
