package me.rerere.rikkahub.ui.pages.software

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.*
import java.time.LocalTime
import kotlin.math.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.LifeRandomPoolIds
import me.rerere.rikkahub.data.repository.LifeRandomDrawResult
import me.rerere.rikkahub.data.repository.LifeRandomRepository
import me.rerere.rikkahub.data.repository.SKY_DAY_MICROS
import me.rerere.rikkahub.data.repository.skyMicros
import me.rerere.rikkahub.data.repository.skyStamp
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import org.koin.compose.koinInject

private data class SkyRequest(
    val forward: Boolean,
    val eligible: Set<String>,
    val previous: String?,
    val historyId: String?,
)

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
    val atlas = rememberObservatoryAtlas()
    val scope = rememberCoroutineScope()
    val pools by
        remember(repository) { repository.observePools() }.collectAsState(initial = emptyList())
    val history by
        remember(repository) { repository.observeHistory() }.collectAsState(initial = emptyList())
    var choices by remember { mutableStateOf<Set<String>?>(null) }
    val selected =
        remember(pools, choices) {
            pools.filter { choices?.contains(it.poolId) ?: !it.adultOnly }.map { it.poolId }.toSet()
        }
    var result by remember { mutableStateOf<LifeRandomDrawResult?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tray by remember { mutableStateOf(Tray.None) }
    var phase by remember { mutableStateOf(SkyPhase.Idle) }
    var request by remember { mutableStateOf<SkyRequest?>(null) }
    var destination by remember { mutableStateOf<String?>(null) }
    var skip by remember { mutableStateOf(false) }
    var scrubbing by remember { mutableStateOf(false) }
    var returnAfterWrite by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val quiet = Infoset.env.reducedMotion || Infoset.env.lowGpu || Infoset.env.thermalSevere
    val haptic = LocalHapticFeedback.current
    val hour = remember { mutableFloatStateOf(LocalTime.now().toSecondOfDay() / 3600f) }
    val elapsed = remember { mutableFloatStateOf(0f) }
    val frame = remember { derivedStateOf { SkyCues.at(elapsed.floatValue) } }
    var landingTick by remember { mutableLongStateOf(0L) }
    var landing by remember { mutableFloatStateOf(hour.floatValue) }
    val displayHour = remember {
        derivedStateOf {
            val f = frame.value.flight
            if (f >= 1f) landing else hour.floatValue + (landing - hour.floatValue) * f
        }
    }
    val sky by remember {
        derivedStateOf {
            if (elapsed.floatValue >= SkyCues.STOP) destination?.let(::skyFor) else null
        }
    }
    val scroll = rememberScrollState()
    val busy = phase.busy
    LaunchedEffect(repository) {
        try {
            repository.ensureBuiltinPools()
            repository.trimHistory()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "观测池暂时无法载入"
        }
    }
    fun runObservation(forward: Boolean, historyId: String? = null) {
        if (phase.busy || saving || (historyId == null && selected.isEmpty())) return
        request = SkyRequest(forward, selected, result?.draw?.sourceObjectId, historyId)
        error = null
        tray = Tray.None
        skip = false
        returnAfterWrite = false
        // Rewind the current result first. This also gives a second back gesture a chance
        // to cancel a redraw before it touches the repository.
        phase = if (phase == SkyPhase.Open) SkyPhase.Return else SkyPhase.Finding
    }
    fun back() {
        when {
            tray != Tray.None -> tray = Tray.None
            phase == SkyPhase.Idle -> onDismiss()
            // Room may have committed already. Let that single call finish and keep it in history.
            phase == SkyPhase.Writing -> returnAfterWrite = true
            phase == SkyPhase.Return -> {
                request = null
                skip = true
            }
            else -> {
                request = null
                error = null
                scrubbing = false
                skip = false
                phase = SkyPhase.Return
            }
        }
    }

    // Only these two transitions can access the repository. Pausing, skipping or changing
    // accessibility settings never restarts either call.
    LaunchedEffect(phase, request) {
        val entry = phase
        val order = request ?: return@LaunchedEffect
        try {
            when (entry) {
                SkyPhase.Finding -> {
                    val old = order.historyId?.let { repository.readDraw(it) }
                    val pool =
                        if (old == null) repository.chooseSkyPool(order.eligible, order.previous)
                        else old.poolIds.firstOrNull().orEmpty()
                    if (phase != entry || request !== order) return@LaunchedEffect
                    if (
                        old != null &&
                            LifeRandomPoolIds.ADULT in old.poolIds &&
                            LifeRandomPoolIds.ADULT !in order.eligible
                    ) {
                        error = "请先在观测池中选中私密池，再回看这条记录"
                        phase = SkyPhase.Idle
                        request = null
                        return@LaunchedEffect
                    }
                    destination = pool
                    result = old
                    // Replay the original virtual instant. Legacy observations used the event's fixed hour.
                landingTick = if (old == null) kotlin.random.Random.nextLong(SKY_DAY_MICROS)
                    else skyMicros(old.draw.drawId) ?: (skyFor(pool).hour * 3_600_000_000L)
                val dial = (landingTick / 3_600_000_000.0).toFloat()
                val start = hour.floatValue
                landing = if (order.forward) start + 24f + dayHour(dial - start)
                    else start - 24f - dayHour(start - dial)
                    phase = SkyPhase.Approach
                }
                SkyPhase.Writing -> {
                    val pool = requireNotNull(destination)
                    check(order.historyId == null && pool in order.eligible)
                    val saved =
                        repository.draw(setOf(pool), previousSourceObjectId = order.previous, observationMicros = landingTick)
                    result = saved
                    if (returnAfterWrite) {
                        request = null
                        phase = SkyPhase.Return
                    } else phase = SkyPhase.Reveal
                }
                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (phase != entry || request !== order) return@LaunchedEffect
            request = null
            phase = SkyPhase.Return
            error =
                when {
                    order.historyId != null -> "这次观测的原文暂时无法读取"
                    e is IllegalArgumentException -> "所选天象里还没有内容，换个池或迁入作品"
                    else -> "观测未完成，请重试"
                }
        }
    }

    LaunchedEffect(phase) {
        if (phase == SkyPhase.Return || phase == SkyPhase.Finding) scroll.scrollTo(0)
    }

    LaunchedEffect(phase, skip, quiet, scrubbing) {
        if (scrubbing) return@LaunchedEffect
        val step = phase
        val target =
            when (step) {
                SkyPhase.Approach -> SkyCues.DRAW.toFloat()
                SkyPhase.Reveal -> SkyCues.END.toFloat()
                SkyPhase.Return -> 0f
                else -> return@LaunchedEffect
            }
        val rate =
            when {
                step == SkyPhase.Return -> 3.6f
                request?.historyId != null -> 2.6f
                else -> 1f
            }
        val duration = (abs(target - elapsed.floatValue) / rate).roundToInt()
        if (!quiet && !skip && duration > 0) {
            animate(
                elapsed.floatValue,
                target,
                animationSpec = tween(duration, easing = LinearEasing),
            ) { value, _ ->
                if (phase == step && !scrubbing) {
                    if (
                        step == SkyPhase.Approach &&
                            elapsed.floatValue < SkyCues.STOP &&
                            value >= SkyCues.STOP
                    )
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    elapsed.floatValue = value
                }
            }
        }
        if (step != phase || scrubbing) return@LaunchedEffect
        elapsed.floatValue = target
        when (step) {
            SkyPhase.Approach -> phase = step.afterApproach(request?.historyId != null)
            SkyPhase.Reveal -> {
                phase = SkyPhase.Open
                skip = false
                request = null
            }
            SkyPhase.Return -> {
                result = null
                destination = null
                phase = if (request != null) SkyPhase.Finding else SkyPhase.Idle
                skip = false
            }
            else -> Unit
        }
    }
    BackHandler { back() }
    val enabled = !busy && !saving
    val reward =
        result?.takeIf {
            phase == SkyPhase.Reveal || phase == SkyPhase.Open || phase == SkyPhase.Return
        }
    val ended = phase == SkyPhase.Open
    val night = Infoset.palette.night
    val observatoryPaper = if (night) Infoset.palette.base else Color(0xfff2f3f6)
    val ink = if (night) Infoset.palette.ink else observatoryInk
    val soft = if (night) Color(0xffb6c5de) else observatorySteel
    Surface(Modifier.fillMaxSize(), color = observatoryPaper, contentColor = ink) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RoundBack(
                    onBack = ::back,
                    label = if (phase == SkyPhase.Idle && tray == Tray.None) "万象" else "返回",
                )
                Text(
                    when (tray) {
                        Tray.None -> "天象台"
                        Tray.Pools -> "观测池"
                        Tray.History -> "最近观测"
                    },
                    Modifier.weight(1f),
                    fontFamily = FontFamily.Serif,
                    letterSpacing = 3.sp,
                    fontSize = 17.sp,
                )
                if (phase.canSkip && !quiet) {
                    SkyAction(
                        SkyGlyph.Skip,
                        if (skip || returnAfterWrite) "读取中" else "跳过",
                        Modifier.testTag("sky.skip"),
                        !skip && !returnAfterWrite,
                    ) {
                        if (phase.canSkip) {
                            skip = true
                            scrubbing = false
                        }
                    }
                } else if (tray == Tray.None) {
                    SkyAction(SkyGlyph.Pools, "观测池，已选 ${selected.size} 项", enabled = enabled) {
                        tray = Tray.Pools
                    }
                    SkyAction(SkyGlyph.History, "历史", enabled = enabled) { tray = Tray.History }
                } else if (tray == Tray.Pools) {
                    SkyAction(SkyGlyph.Import, "迁入作品", enabled = enabled) { onImport() }
                    SkyAction(SkyGlyph.Check, "完成", enabled = selected.isNotEmpty()) {
                        tray = Tray.None
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val height = maxHeight
                val wide = maxWidth >= 580.dp && maxWidth > height
                val initial = (height - 144.dp).coerceIn(216.dp, maxOf(510.dp, maxWidth * 1.48f))
                val edge =
                    if (wide) height
                    else
                        initial +
                            (minOf(initial, maxOf(156.dp, height * .45f)) - initial) *
                                frame.value.settle
                val lens: @Composable () -> Unit = {
                    Box(Modifier.fillMaxWidth().height(edge).clipToBounds()) {
                        TimeWheel(
                            atlas,
                            hour,
                            displayHour,
                            destination?.let(::skyFor),
                            frame,
                            elapsed,
                            quiet,
                            enabled && !ended && selected.isNotEmpty(),
                            phase,
                            request?.forward ?: true,
                            scrubbing,
                            onScrub = { scrubbing = it },
                        ) {
                            runObservation(it)
                        }
                        if (wide) {
                            // Fade the wash into the reading column instead of cutting the cloud.
                            Canvas(Modifier.matchParentSize()) {
                                drawRect(
                                    Brush.horizontalGradient(
                                        listOf(observatoryPaper.copy(alpha = 0f), observatoryPaper),
                                        startX = size.width * .79f,
                                        endX = size.width.coerceAtLeast(1f),
                                    )
                                )
                            }
                        }
                    }
                }
                val detail: @Composable () -> Unit = {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 26.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (reward != null) {
                            key(reward.draw.drawId) {
                                var source by remember { mutableStateOf(false) }
                                val lift = frame.value.settle
                                val meta =
                                    pools
                                        .filter { it.poolId in reward.poolIds }
                                        .joinToString(" · ") { it.label }
                                val caption =
                                    listOfNotNull(
                                            sky?.title,
                                            skyStamp(landingTick),
                                            meta.takeIf { it.isNotBlank() },
                                        )
                                        .joinToString("   ·   ")
                                Text(
                                    caption,
                                    Modifier.graphicsLayer { alpha = lift },
                                    color = soft,
                                    fontFamily = FontFamily.Serif,
                                    letterSpacing = 1.sp,
                                    fontSize = 13.sp,
                                )
                                Text(
                                    reward.title,
                                    Modifier.graphicsLayer {
                                        alpha = lift.rise(.02f, .48f)
                                        val q = 1f - lift
                                        translationY =
                                            if (wide) 0f
                                            else -q * (edge.toPx() * .5f + 31.dp.toPx())
                                        translationX =
                                            if (wide) -q * 220.dp.toPx() else q * 64.dp.toPx()
                                        scaleX = .18f + .82f * lift
                                        scaleY = scaleX
                                        rotationZ = -14f * q
                                    },
                                    fontFamily = FontFamily.Serif,
                                    fontSize = 26.sp,
                                    lineHeight = 33.sp,
                                    color =
                                        androidx.compose.ui.graphics.lerp(
                                            Color.White,
                                            ink,
                                            lift.rise(.36f, .8f),
                                        ),
                                )
                                androidx.compose.foundation.text.selection.SelectionContainer(
                                    Modifier.graphicsLayer {
                                        alpha = frame.value.body
                                        translationY = (1f - frame.value.body) * 12.dp.toPx()
                                    }
                                ) {
                                    Text(
                                        reward.text,
                                        color = ink,
                                        fontSize = 16.sp,
                                        lineHeight = 27.sp,
                                    )
                                }
                                if (source)
                                    Text(
                                        if (reward.sourceAvailable) reward.sourcePath
                                        else "原来源已不可用，当前为观测时的快照",
                                        color = soft,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                Row(
                                    Modifier.fillMaxWidth().graphicsLayer {
                                        alpha = frame.value.body
                                    },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SkyAction(
                                        SkyGlyph.Source,
                                        if (source) "收起来源" else "来源",
                                        enabled = enabled,
                                    ) {
                                        source = !source
                                    }
                                    SkyAction(
                                        if (reward.draw.favorite) SkyGlyph.Saved else SkyGlyph.Save,
                                        if (reward.draw.favorite) "取消收藏" else "收藏",
                                        enabled = enabled && (reward.draw.favorite || history.any { it.drawId == reward.draw.drawId }),
                                    ) {
                                        if (enabled) {
                                            saving = true
                                            scope.launch {
                                                try {
                                                    val draw =
                                                        repository.setFavorite(
                                                            reward.draw.drawId,
                                                            !reward.draw.favorite,
                                                        )
                                                    if (result?.draw?.drawId == draw.drawId)
                                                        result = reward.copy(draw = draw)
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
                                    }
                                    Spacer(Modifier.weight(1f))
                                    SkyAction(
                                        SkyGlyph.Replay,
                                        "再看一次",
                                        Modifier.testTag("sky.observe"),
                                        enabled,
                                    ) {
                                        if (selected.isEmpty()) tray = Tray.Pools
                                        else runObservation(true)
                                    }
                                }
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        skyTime(displayHour.value),
                                        fontFamily = FontFamily.Serif,
                                        fontSize = 44.sp,
                                        letterSpacing = 1.sp,
                                    )
                                    Text(
                                        when {
                                            scrubbing -> "松手继续"
                                            phase.canSeek && !skip && !quiet ->
                                                sky?.title ?: "转动可回拨"
                                            busy -> "观测中"
                                            selected.isEmpty() -> "选择观测池"
                                            else -> "转动星环，松手观测"
                                        },
                                        fontSize = 14.sp,
                                        color = soft,
                                        letterSpacing = 1.sp,
                                    )
                                }
                                if (!busy) {
                                    SkyAction(
                                        SkyGlyph.Observe,
                                        if (selected.isEmpty()) "选择天象" else "现在观测",
                                        Modifier.testTag("sky.observe"),
                                        enabled,
                                    ) {
                                        if (selected.isEmpty()) tray = Tray.Pools
                                        else runObservation(true)
                                    }
                                }
                            }
                        }
                        if (error != null && !busy) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    error.orEmpty(),
                                    Modifier.weight(1f).semantics {
                                        liveRegion = LiveRegionMode.Polite
                                    },
                                    color = ink,
                                )
                                if (reward == null)
                                    SkyAction(SkyGlyph.Import, "迁入作品", action = onImport)
                                SkyAction(SkyGlyph.Back, "返回") { error = null }
                            }
                        }
                        Spacer(Modifier.height(15.dp))
                    }
                }
                if (tray == Tray.None) {
                    if (wide)
                        Row(
                            Modifier.fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1.26f)) { lens() }
                            Box(Modifier.weight(1f).verticalScroll(scroll)) { detail() }
                        }
                    else
                        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
                            lens()
                            detail()
                        }
                } else
                    Column(
                        Modifier.fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 23.dp, vertical = 16.dp)
                    ) {
                        if (tray == Tray.Pools) {
                            pools.forEach { pool ->
                                val active = pool.poolId in selected
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(role = Role.Checkbox) {
                                            choices =
                                                if (active) selected - pool.poolId
                                                else selected + pool.poolId
                                            if (
                                                active &&
                                                    pool.adultOnly &&
                                                    result?.poolIds?.contains(pool.poolId) == true
                                            ) {
                                                result = null
                                                destination = null
                                                elapsed.floatValue = 0f
                                                phase = SkyPhase.Idle
                                            }
                                        }
                                        .semantics { stateDescription = if (active) "已选" else "未选" }
                                        .padding(vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        active,
                                        null,
                                        colors =
                                            CheckboxDefaults.colors(
                                                checkedColor = ink,
                                                uncheckedColor = soft,
                                                checkmarkColor = observatoryPaper,
                                            ),
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Text(
                                        skyFor(pool.poolId).title,
                                        Modifier.weight(1f),
                                        color = ink,
                                    )
                                    Text(
                                        if (pool.adultOnly) "私密" else pool.label,
                                        Modifier.weight(1f),
                                        color = soft,
                                    )
                                }
                            }
                        } else {
                            var saved by remember { mutableStateOf(false) }
                            var page by remember { mutableIntStateOf(0) }
                            val rows = if (saved) key(page) {
                                val favorites by remember(repository, page) {
                                    repository.observeSavedDraws(page)
                                }.collectAsState(initial = emptyList())
                                favorites
                            } else history
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilterChip(!saved, onClick = { saved = false }, label = { Text("最近 10 次") })
                                FilterChip(saved, onClick = { saved = true }, label = { Text("收藏") })
                            }
                            if (rows.isEmpty()) Text(if (saved) "这里还没有收藏。" else "观测后可以在这里回看。", color = soft)
                            rows.take(10).forEach { draw ->
                                val stamp =
                                    java.text
                                        .SimpleDateFormat(
                                            "MM.dd  HH:mm:ss",
                                            java.util.Locale.getDefault(),
                                        )
                                        .format(java.util.Date(draw.drawnAt))
                                Row(
                                    Modifier.fillMaxWidth()
                                        .clickable(onClickLabel = "回看") {
                                            runObservation(true, draw.drawId)
                                        }
                                        .padding(vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(stamp, color = ink)
                                        skyMicros(draw.drawId)?.let { tick ->
                                            Text("星盘 · " + skyStamp(tick), fontSize = 12.sp,
                                                fontFamily = FontFamily.Monospace, color = soft)
                                        }
                                    }
                                    if (draw.favorite)
                                        SkyMark(
                                            SkyGlyph.Saved,
                                            Modifier.size(21.dp).semantics {
                                                contentDescription = "已收藏"
                                            },
                                        )
                                    SkyMark(
                                        SkyGlyph.Replay,
                                        Modifier.padding(start = 18.dp).size(23.dp),
                                    )
                                }
                            }
                            if (saved && (page > 0 || rows.size > 10)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    TextButton({ page-- }, enabled = page > 0) { Text("上一页", color = soft) }
                                    TextButton({ page++ }, enabled = rows.size > 10) { Text("下一页", color = soft) }
                                }
                            }
                        }
                    }
            }
        }
    }
}

private enum class SkyGlyph {
    Back,
    History,
    Replay,
    Observe,
    Save,
    Saved,
    Source,
    Import,
    Check,
    Pools,
    Skip,
}

@Composable
private fun SkyAction(
    glyph: SkyGlyph,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    val primary = glyph == SkyGlyph.Observe
    IconButton(
        onClick = action,
        enabled = enabled,
        modifier =
            modifier.size(if (primary) 70.dp else 48.dp).semantics { contentDescription = label },
    ) {
        SkyMark(
            glyph,
            Modifier.size(if (primary) 66.dp else 23.dp).graphicsLayer {
                alpha = if (enabled) 1f else .42f
            },
        )
    }
}

@Composable
private fun SkyMark(glyph: SkyGlyph, modifier: Modifier) {
    val night = Infoset.palette.night
    val markInk = if (night) Infoset.palette.ink else observatoryInk
    Canvas(modifier) {
        val r = size.minDimension * .5f
        val c = center
        val ink = markInk
        val w = 1.48.dp.toPx()
        fun p(x: Float, y: Float) = c + Offset(x, y) * r
        fun line(x: Float, y: Float, u: Float, v: Float) =
            drawLine(ink, p(x, y), p(u, v), w, StrokeCap.Round)
        fun circle(x: Float, y: Float, d: Float) =
            drawCircle(ink, d * r, p(x, y), style = Stroke(w))
        when (glyph) {
            SkyGlyph.Back -> {
                line(.22f, -.61f, -.4f, 0f)
                line(-.4f, 0f, .22f, .61f)
            }
            SkyGlyph.History,
            SkyGlyph.Replay -> {
                drawArc(
                    ink,
                    208f,
                    294f,
                    false,
                    p(-.74f, -.74f),
                    androidx.compose.ui.geometry.Size(r * 1.48f, r * 1.48f),
                    style = Stroke(w, cap = StrokeCap.Round),
                )
                line(-.72f, -.69f, -.72f, -.24f)
                line(-.72f, -.24f, -.29f, -.24f)
                if (glyph == SkyGlyph.History) {
                    line(0f, -.4f, 0f, 0f)
                    line(0f, 0f, .28f, .17f)
                }
            }
            SkyGlyph.Observe -> {
                drawCircle(
                    Brush.linearGradient(
                        if (night) listOf(Color(0xffa5bce6), Color(0xff273654), Color(0xff63779a))
                        else listOf(Color.White, Color(0xffb9c4d5), Color(0xffe6e9f1), Color.White)
                    ),
                    r * .96f,
                )
                drawCircle(
                    Brush.radialGradient(
                        if (night) listOf(Color(0xff344762), Color(0xff11192e))
                        else listOf(Color.White, Color(0xffd8dfe9)),
                        p(-.31f, -.34f),
                        r * 1.32f,
                    ),
                    r * .86f,
                )
                drawCircle(ink, r * .96f, style = Stroke(.66.dp.toPx()))
                fourStar(c, r * .49f, ink, 1f)
                rotate(-27f) {
                    drawOval(
                        ink,
                        p(-.63f, -.14f),
                        androidx.compose.ui.geometry.Size(1.26f * r, .28f * r),
                        style = Stroke(.93.dp.toPx()),
                    )
                }
            }
            SkyGlyph.Save,
            SkyGlyph.Saved -> {
                val path = androidx.compose.ui.graphics.Path()
                listOf(p(-.5f, -.7f), p(.5f, -.7f), p(.5f, .74f), p(0f, .38f), p(-.5f, .74f))
                    .forEachIndexed { i, q ->
                        if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y)
                    }
                path.close()
                if (glyph == SkyGlyph.Saved) drawPath(path, ink)
                drawPath(path, ink, style = Stroke(w))
            }
            SkyGlyph.Source -> {
                circle(0f, 0f, .76f)
                line(0f, -.05f, 0f, .4f)
                drawCircle(ink, w * .7f, p(0f, -.37f))
            }
            SkyGlyph.Import -> {
                line(-.74f, .28f, -.74f, .66f)
                line(.74f, .28f, .74f, .66f)
                line(-.74f, .66f, .74f, .66f)
                line(0f, -.78f, 0f, .26f)
                line(-.34f, -.05f, 0f, .26f)
                line(0f, .26f, .34f, -.05f)
            }
            SkyGlyph.Check -> {
                line(-.63f, .02f, -.19f, .47f)
                line(-.19f, .47f, .68f, -.52f)
            }
            SkyGlyph.Pools -> {
                for (i in -1..1) {
                    val x = if (i == 0) .34f else -.31f
                    val y = i * .51f
                    line(-.74f, y, x - .15f, y)
                    circle(x, y, .146f)
                    line(x + .15f, y, .74f, y)
                }
            }
            SkyGlyph.Skip -> {
                line(-.52f, -.52f, .14f, 0f)
                line(.14f, 0f, -.52f, .52f)
                line(.56f, -.53f, .56f, .53f)
            }
        }
    }
}

@Composable
private fun TimeWheel(
    atlas: ObservatoryAtlas?,
    hour: MutableFloatState,
    displayHour: State<Float>,
    sky: SkyEvent?,
    frame: State<SkyFrame>,
    elapsed: MutableFloatState,
    quiet: Boolean,
    enabled: Boolean,
    phase: SkyPhase,
    forward: Boolean,
    scrubbing: Boolean,
    onScrub: (Boolean) -> Unit,
    observe: (Boolean) -> Unit,
) {
    val clock = rememberAmbientSeconds(paused = quiet || scrubbing)
    val haptic = LocalHapticFeedback.current
    val onRoll by rememberUpdatedState(observe)
    val seek = !quiet && phase.canSeek
    val turn =
        Modifier.pointerInput(enabled, phase, seek) {
            if (!enabled && !seek) return@pointerInput
            var start = 0f
            var travel = 0f
            var direction = 0f
            var seeking = false
            try {
                detectDragGestures(
                    onDragStart = {
                        start = if (seek) elapsed.floatValue else hour.floatValue
                        travel = 0f
                        direction = 0f
                        if (seek) {
                            seeking = true
                            onScrub(true)
                        }
                    },
                    onDragCancel = {
                        if (seek) {
                            elapsed.floatValue = start
                            seeking = false
                            onScrub(false)
                        } else hour.floatValue = start
                    },
                    onDragEnd = {
                        if (seek) {
                            seeking = false
                            onScrub(false)
                        } else if (abs(travel) >= 1.5f) onRoll(direction >= 0f)
                        else hour.floatValue = start
                    },
                ) { change, _ ->
                    val c = Offset(size.width * .5f, size.height * .5f)
                    val before = change.previousPosition - c
                    val after = change.position - c
                    val minRadius = minOf(size.width, size.height) * .11f
                    if (minOf(before.getDistance(), after.getDistance()) >= minRadius) {
                        val delta = dialStep(atan2(before.y, before.x), atan2(after.y, after.x))
                        travel += delta
                        if (abs(delta) > .005f) direction = delta
                        if (seek) {
                            elapsed.floatValue =
                                SkyCues.scrub(start, travel, forward, phase == SkyPhase.Reveal)
                        } else {
                            val old = hour.floatValue
                            hour.floatValue = start + travel
                            if (!quiet && floor(old) != floor(hour.floatValue))
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    }
                    change.consume()
                }
            } finally {
                if (seeking) onScrub(false)
            }
        }
    Canvas(
        Modifier.fillMaxSize()
            .testTag("sky.dial")
            .then(turn)
            .then(
                if (enabled) Modifier.clickable(onClickLabel = "观测天象") { onRoll(true) }
                else Modifier
            )
            .semantics { contentDescription = if (seek) "转动星盘可回拨，松手继续" else sky?.title ?: "时间星盘" }
    ) {
        val moment = frame.value
        observatory(
            displayHour.value,
            sky,
            clock.value,
            moment.flight,
            moment.reveal,
            moment.settle,
            quiet,
            atlas,
        )
    }
}
