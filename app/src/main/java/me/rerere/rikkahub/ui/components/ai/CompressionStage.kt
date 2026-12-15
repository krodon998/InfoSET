package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.*
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
import me.rerere.rikkahub.ui.pages.software.visual.rememberAmbientSeconds

/** The slot takes space from the message viewport. The draft and the chat stay interactive. */
@Composable
internal fun CompressionStage(
    visible: Boolean,
    usage: Float?,
    window: () -> CompressionWindow,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    AnimatedVisibility(
        visible,
        modifier = modifier,
        enter =
            if (still) EnterTransition.None
            else expandVertically(InfosetMotion.share(), expandFrom = Alignment.Bottom) + fadeIn(),
        exit =
            if (still) ExitTransition.None
            else
                shrinkVertically(InfosetMotion.cancel(), shrinkTowards = Alignment.Bottom) +
                    fadeOut(),
    ) {
        CompressionPanel(
            usage,
            window(),
            busy,
            still,
            Modifier.fillMaxWidth(),
            onDismiss,
            { note, keep -> if (visible) onConfirm(note, keep) },
        )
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
    val sheets = rememberPearl(still, false)
    val large = LocalDensity.current.fontScale > 1.26f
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

    val ink = MaterialTheme.colorScheme.onSurface
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    val scroll = rememberScrollState()
    var submitted by remember { mutableStateOf(false) }
    LaunchedEffect(more) {
        if (more) {
            withFrameNanos {}
            scroll.scrollTo(scroll.maxValue)
        }
    }
    BoxWithConstraints(
        modifier.semantics { paneTitle = "压缩历史" }.testTag("chat.compression.inline"),
        contentAlignment = Alignment.Center,
    ) {
        val skyHeight =
            minOf(
                maxWidth * .78f,
                (maxHeight - if (more) 184.dp else 104.dp).coerceIn(84.dp, 334.dp),
            )
        Column(
            Modifier.widthIn(max = 532.dp)
                .fillMaxWidth()
                .padding(horizontal = 15.dp)
                .verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth()) {
                Canvas(
                    Modifier.fillMaxWidth()
                        .height(skyHeight)
                        .clipToBounds()
                        .semantics { contentDescription = "拖动行星，转动星环" }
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
                                    (pitch + delta.y / size.height.coerceAtLeast(1) * 2f).coerceIn(
                                        -1f,
                                        1f,
                                    )
                            }
                        }
                ) {
                    pearl(
                        pearlPhase(clock.value, longitude, pitch, drag, still),
                        keepFraction,
                        sheets,
                        tint,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "压缩历史",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        color = ink,
                    )
                    if (load != null)
                        Text(
                            load,
                            Modifier.semantics { contentDescription = "上次上下文用量 $load" },
                            style = MaterialTheme.typography.labelMedium,
                            color = tint,
                        )
                }
            }
            if (more) {
                BasicTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .semantics { contentDescription = "附加说明" },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = ink),
                    cursorBrush = SolidColor(ink),
                    maxLines = 4,
                    minLines = 2,
                    decorationBox = { inner ->
                        if (note.isBlank())
                            Text(
                                "希望摘要保留的细节",
                                color = tint,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        inner()
                    },
                )
            }
            val status = warning ?: if (window.requiredTail > 0) "待处理的工具保留原文" else null
            if (status != null)
                Text(
                    status,
                    color = if (warning == null) tint else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "摘要 ${plan.summarized} 条",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = tint,
                )
                Text(
                    "保留最近 ${plan.kept} 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = ink,
                )
            }
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 10.dp).height(14.dp)) {
                val cut = Offset(size.width * (1f - keepFraction), center.y)
                drawLine(tint.copy(.38f), Offset(0f, center.y), cut, .83.dp.toPx())
                drawLine(ink, cut, Offset(size.width, center.y), 1.5.dp.toPx())
                fourStar(cut, 3.6.dp.toPx(), ink)
            }
            Row(
                Modifier.fillMaxWidth().padding(bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                OrbitAction(OrbitGlyph.Close, ink) { onDismiss() }
                OrbitAction(
                    OrbitGlyph.Note,
                    if (more || note.isNotBlank()) MaterialTheme.colorScheme.primary else tint,
                    active = more || note.isNotBlank(),
                ) {
                    more = !more
                }
                OrbitAction(OrbitGlyph.Minus, tint, keep > minKeep) {
                    text = (keep - 1).coerceAtLeast(minKeep).toString()
                }
                BasicTextField(
                    value = text,
                    onValueChange = { v ->
                        if (v.length <= 8 && v.all { it in '0'..'9' }) text = v
                    },
                    singleLine = true,
                    modifier =
                        Modifier.weight(1f).padding(vertical = 11.dp).semantics {
                            contentDescription = "原样保留的消息条数"
                        },
                    textStyle =
                        MaterialTheme.typography.titleMedium.copy(
                            textAlign = TextAlign.Center,
                            color = ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = if (large) 14.sp else 17.sp,
                        ),
                    cursorBrush = SolidColor(ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OrbitAction(OrbitGlyph.Plus, tint, keep < maxKeep) {
                    text = (keep + 1).coerceAtMost(maxKeep).toString()
                }
                Spacer(Modifier.width(8.dp))
                OrbitAction(OrbitGlyph.Check, ink, warning == null && !submitted) {
                    if (!submitted) {
                        submitted = true
                        onConfirm(note, window.rawTail(keep))
                    }
                }
            }
        }
    }
}

private enum class OrbitGlyph(val label: String) {
    Close("收起压缩历史"),
    Note("附加说明"),
    Minus("减少保留条数"),
    Plus("增加保留条数"),
    Check("开始压缩"),
}

@Composable
private fun OrbitAction(
    glyph: OrbitGlyph,
    ink: Color,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val confirm = glyph == OrbitGlyph.Check
    val tone =
        if (confirm) MaterialTheme.colorScheme.surface else ink.copy(if (enabled) 1f else .32f)
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier =
            Modifier.size(48.dp)
                .then(if (confirm) Modifier.testTag("chat.compression.confirm") else Modifier)
                .semantics {
                    contentDescription = glyph.label
                    if (glyph == OrbitGlyph.Note) selected = active
                },
    ) {
        Canvas(
            Modifier.size(41.dp)
                .then(
                    if (confirm)
                        Modifier.clip(CircleShape).background(ink.copy(if (enabled) 1f else .28f))
                    else Modifier
                )
        ) {
            val d = size.width / 40f
            fun line(a: Float, b: Float, c: Float, e: Float) {
                drawLine(
                    tone,
                    Offset(a * d, b * d),
                    Offset(c * d, e * d),
                    1.85f * d,
                    cap = StrokeCap.Round,
                )
            }
            when (glyph) {
                OrbitGlyph.Close -> {
                    line(13f, 17f, 20f, 24f)
                    line(20f, 24f, 27f, 17f)
                }
                OrbitGlyph.Note -> {
                    rotate(39f, center) {
                        drawRoundRect(
                            tone,
                            Offset(16.8f * d, 10.5f * d),
                            Size(6.4f * d, 14.7f * d),
                            CornerRadius(1.3f * d),
                            style = Stroke(1.55f * d),
                        )
                        line(17f, 14f, 23f, 14f)
                        line(17f, 25f, 20f, 30f)
                        line(20f, 30f, 23f, 25f)
                    }
                    if (active) drawCircle(tone, 2.2f * d, Offset(29f * d, 28f * d))
                }
                OrbitGlyph.Plus,
                OrbitGlyph.Minus -> {
                    line(13f, 20f, 27f, 20f)
                    if (glyph == OrbitGlyph.Plus) line(20f, 13f, 20f, 27f)
                }
                OrbitGlyph.Check -> {
                    line(12f, 20f, 18f, 26f)
                    line(18f, 26f, 28.5f, 14.5f)
                }
            }
        }
    }
}

/** Keep the actual list composed while the composer retains its own IME and dock insets. */
@Composable
internal fun CompressionTimeline(
    visible: Boolean,
    insets: PaddingValues,
    controls: @Composable (Modifier) -> Unit,
    messages: @Composable (PaddingValues) -> Unit,
) {
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val reveal by
        animateFloatAsState(
            if (visible) 1f else 0f,
            if (still) snap() else if (visible) InfosetMotion.share() else InfosetMotion.cancel(),
            label = "Composer clearance",
        )
    val top = insets.calculateTopPadding()
    val bottom = insets.calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val space = (maxHeight - top - bottom).coerceAtLeast(0.dp)
        val limit = (space * .71f).coerceIn(minOf(224.dp, space), space)
        Column(Modifier.fillMaxSize().padding(bottom = bottom * reveal)) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                messages(PaddingValues(top = top, bottom = bottom * (1f - reveal)))
            }
            controls(Modifier.fillMaxWidth().heightIn(max = limit))
        }
    }
}
