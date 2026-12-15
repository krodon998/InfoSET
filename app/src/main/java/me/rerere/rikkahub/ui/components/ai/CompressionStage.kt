package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds
import me.rerere.rikkahub.ui.pages.software.visual.window as motionWindow

/**
 * The dialog and picker occupy different windows. Measure on screen, never relative to either root.
 */
@Composable
internal fun CompressionStage(
    origin: Rect,
    usage: Float?,
    window: CompressionWindow,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val phase = remember { Animatable(if (still) 1f else 0f) }
    var leaving by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    val latestClose by rememberUpdatedState(onDismiss)
    val start = remember { origin }
    var panel by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(leaving, still) {
        val end = if (leaving) 0f else 1f
        if (still) phase.snapTo(end) else phase.animateTo(end, InfosetMotion.share(.001f))
        if (leaving) latestClose()
    }
    fun close() {
        if (!submitted) leaving = true
    }
    Dialog(
        onDismissRequest = ::close,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().imePadding(),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.matchParentSize()
                    .clickable(interactionSource = null, indication = null, onClick = ::close)
                    .clearAndSetSemantics {}
            )
            CompressionPanel(
                usage,
                window,
                busy,
                still,
                Modifier.widthIn(max = 456.dp)
                    .fillMaxWidth(.94f)
                    .heightIn(max = maxHeight * .97f)
                    .onGloballyPositioned { panel = Rect(it.positionOnScreen(), it.size.toSize()) }
                    .graphicsLayer {
                        val t = phase.value.coerceIn(0f, 1f)
                        val anchored =
                            !start.isEmpty &&
                                start.topLeft.isFinite &&
                                !panel.isEmpty &&
                                panel.topLeft.isFinite
                        val delta =
                            if (anchored) start.center - panel.center else Offset(0f, 24.dp.toPx())
                        val scale =
                            if (anchored) (start.width / panel.width).coerceIn(.09f, .9f) else .94f
                        scaleX = scale + (1f - scale) * t
                        scaleY = scaleX
                        translationX = delta.x * (1f - t)
                        translationY = delta.y * (1f - t)
                        alpha = motionWindow(t, 0f, .32f)
                    },
                onDismiss = ::close,
                onConfirm = { prompt, n ->
                    if (!leaving && !submitted && !busy && window.plan(n).enabled) {
                        submitted = true
                        onConfirm(prompt, n)
                    }
                },
            )
        }
    }
}

@Composable
internal fun CompressionPanel(
    usage: Float?,
    window: CompressionWindow,
    busy: Boolean,
    still: Boolean,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    val p = Infoset.palette
    val large = LocalDensity.current.fontScale > 1.24f
    var more by rememberSaveable { mutableStateOf(false) }
    var note by rememberSaveable { mutableStateOf("") }
    val minKeep = window.plan(window.requiredTail).kept
    val maxKeep = (window.count - 1).coerceAtLeast(0)
    var text by rememberSaveable(minKeep, maxKeep) { mutableStateOf(minKeep.toString()) }
    val keep = text.toIntOrNull() ?: minKeep
    val plan = window.plan(window.rawTail(keep))
    val warning =
        when {
            busy -> "本轮结束后可以压缩"
            text.isEmpty() -> "填入要原样保留的条数"
            window.count == 0 -> "还没有新的消息可压缩"
            !window.ready -> "先处理等待确认的工具"
            keep < minKeep -> "至少保留最近 ${minKeep} 条，包含待处理的工具"
            !plan.enabled || keep > maxKeep -> "至少留一条消息用于摘要"
            else -> null
        }
    var longitude by remember { mutableFloatStateOf(0f) }
    var pitch by remember { mutableFloatStateOf(0f) }
    var held by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var glide by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(still) {
        onDispose {
            glide?.cancel()
            held = false
        }
    }
    val drag by
        animateFloatAsState(
            if (held) 1f else 0f,
            when {
                still -> snap()
                held -> InfosetMotion.press()
                else -> InfosetMotion.release()
            },
            label = "Lens depth",
        )
    val keepFraction by
        animateFloatAsState(
            plan.kept.toFloat() / window.count.coerceAtLeast(1),
            if (still) snap() else InfosetMotion.share(),
            label = "Originals",
        )
    val clock = rememberAmbientSeconds(paused = still || held)
    val load = usage?.takeIf { it.isFinite() && it >= 0f }?.let { "${(it*100).roundToInt()}%" }
    val panelShape = CutCornerShape(topEnd = 21.dp, bottomStart = 9.dp)
    val scroll = rememberScrollState()
    LaunchedEffect(more) {
        if (more) {
            withFrameNanos {}
            scroll.scrollTo(scroll.maxValue)
        }
    }
    BoxWithConstraints(
        modifier
            .clip(panelShape)
            .background(p.sheet)
            .border(.8.dp, p.line2, panelShape)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
            .semantics { paneTitle = "压缩历史" }
            .testTag("chat.compression.dialog")
    ) {
        val short = maxHeight < 470.dp
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth().background(Color(0xff091528))) {
                    Canvas(
                        Modifier.fillMaxWidth()
                            .then(
                                if (short) Modifier.height(105.dp) else Modifier.aspectRatio(1.58f)
                            )
                            .testTag("chat.compression.lens")
                            .pointerInput(still) {
                                val tracker = VelocityTracker()
                                detectDragGestures(
                                    onDragStart = {
                                        glide?.cancel()
                                        tracker.resetTracking()
                                        held = true
                                    },
                                    onDragEnd = {
                                        held = false
                                        val velocity =
                                            (tracker.calculateVelocity().x * 6.2831855f /
                                                    size.width.coerceAtLeast(1))
                                                .coerceIn(-8f, 8f)
                                        if (!still)
                                            glide =
                                                scope.launch {
                                                    animate(
                                                        longitude,
                                                        longitude + velocity * .105f,
                                                        velocity,
                                                        InfosetMotion.share(.001f),
                                                    ) { v, _ ->
                                                        longitude = v
                                                    }
                                                }
                                    },
                                    onDragCancel = { held = false },
                                ) { change, delta ->
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    change.consume()
                                    longitude =
                                        (longitude +
                                            delta.x / size.width.coerceAtLeast(1) * 6.2831855f) %
                                            6.2831855f
                                    pitch =
                                        (pitch + delta.y / size.height.coerceAtLeast(1) * 2f)
                                            .coerceIn(-1f, 1f)
                                }
                            }
                    ) {
                        archiveLens(
                            clock.value,
                            longitude,
                            pitch,
                            keepFraction,
                            usage,
                            if (still) 0f else drag * .38f,
                            still,
                        )
                    }
                    Row(
                        Modifier.align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(listOf(Color.Transparent, Color(0xd6071428)))
                            )
                            .padding(start = 17.dp, end = 17.dp, top = 17.dp, bottom = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "压缩历史",
                            Modifier.weight(1f),
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (load != null && !large)
                            Text("上次用量  $load", color = Color(0xffffd599), fontSize = 12.sp)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 17.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (large && load != null) Text("上次上下文用量  $load", color = p.ink2)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (large) "留原文" else "保留最近消息",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.titleMedium,
                            color = p.ink,
                        )
                        IconButton(
                            onClick = { text = (keep - 1).coerceAtLeast(minKeep).toString() },
                            enabled = keep > minKeep,
                        ) {
                            Text(
                                "−",
                                Modifier.semantics { contentDescription = "减少保留条数" },
                                fontSize = 23.sp,
                            )
                        }
                        androidx.compose.foundation.text.BasicTextField(
                            value = text,
                            onValueChange = { s ->
                                if (s.length <= 8 && s.all { it in '0'..'9' }) text = s
                            },
                            singleLine = true,
                            modifier =
                                Modifier.widthIn(min = 47.dp, max = 84.dp)
                                    .background(p.ice, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 5.dp, vertical = 11.dp)
                                    .semantics { contentDescription = "原样保留的消息条数" },
                            textStyle =
                                MaterialTheme.typography.titleMedium.copy(
                                    textAlign = TextAlign.Center,
                                    color = p.ink,
                                    fontFamily = FontFamily.Monospace,
                                ),
                            cursorBrush = SolidColor(p.accent),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        IconButton(
                            onClick = { text = (keep + 1).coerceAtMost(maxKeep).toString() },
                            enabled = keep < maxKeep,
                        ) {
                            Text(
                                "＋",
                                Modifier.semantics { contentDescription = "增加保留条数" },
                                fontSize = 22.sp,
                            )
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                        val step = size.width / 48f
                        for (i in 0 until 48) {
                            val x = (i + .5f) * step
                            val original = i >= 48 - (keepFraction * 48).roundToInt()
                            drawLine(
                                if (original) p.gold else p.accent,
                                Offset(x, 0f),
                                Offset(x, size.height),
                                (step * .62f).coerceAtLeast(1f),
                                alpha = if (original) 1f else .74f,
                            )
                        }
                    }
                    Text(
                        warning
                            ?: if (large) "摘要 ${plan.summarized} 条   原文 ${plan.kept} 条"
                            else "${plan.summarized} 条合成摘要，${plan.kept} 条保留原文",
                        color = if (warning != null) MaterialTheme.colorScheme.error else p.ink,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (warning == null && window.requiredTail > 0)
                        Text(
                            "待处理的工具保留在原文中",
                            color = p.ink2,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    TextButton(onClick = { more = !more }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (more) "收起附加说明" else if (note.isBlank()) "＋  指定要保留的内容" else "编辑附加说明"
                        )
                    }
                    if (more) {
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text("附加说明（可选）") },
                            modifier = Modifier.fillMaxWidth(),
                            maxLines = 4,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Button(
                    onClick = { onConfirm(note, window.rawTail(keep)) },
                    enabled = warning == null,
                    modifier =
                        Modifier.weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("chat.compression.confirm"),
                ) {
                    Text("开始压缩")
                }
            }
        }
    }
}
