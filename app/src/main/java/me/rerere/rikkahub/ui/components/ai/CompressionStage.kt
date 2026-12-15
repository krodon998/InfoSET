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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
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
import me.rerere.rikkahub.ui.pages.software.visual.fourStar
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
                    .fillMaxWidth(.966f)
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
    val glass = rememberPrismGlass(still)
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
    val panelShape = RoundedCornerShape(34.dp)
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
            .background(marine)
            .border(.96.dp, opalEdge(), panelShape)
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
            .semantics { paneTitle = "压缩历史" }
            .testTag("chat.compression.dialog")
    ) {
        val short = maxHeight < 490.dp
        val skyHeight =
            if (short) 144.dp
            else
                minOf(
                    (maxHeight - if (large) 327.dp else 222.dp).coerceAtLeast(194.dp),
                    maxWidth * 1.35f,
                )
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(scroll),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth()) {
                    Canvas(
                        Modifier.fillMaxWidth()
                            .height(skyHeight)
                            .clipToBounds()
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    Brush.verticalGradient(
                                        0f to marine.copy(.78f),
                                        .18f to Color.Transparent,
                                        .74f to Color.Transparent,
                                        1f to marine,
                                    )
                                )
                            }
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
                            if (still) 0f else drag * .65f,
                            still,
                            glass,
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 21.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "压缩历史",
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Medium,
                            fontSize = if (short) 16.sp else 21.sp,
                            letterSpacing = .9.sp,
                            color = Color.White,
                        )
                        if (load != null && !large)
                            Text(
                                "用量  $load",
                                Modifier.prismatic(glass?.sky)
                                    .padding(horizontal = 13.dp, vertical = 7.dp)
                                    .semantics { contentDescription = "上次上下文用量 $load" },
                                fontSize = 12.sp,
                                color = glow,
                            )
                    }
                }
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 19.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    if (large && load != null)
                        Text("上次上下文用量  $load", fontSize = 13.sp, color = glow)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(
                            Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                if (large) "留原文" else "保留最近消息",
                                color = Color.White,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (warning == null && !large)
                                Text(
                                    "${plan.summarized} 条合成摘要",
                                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                    fontSize = 12.sp,
                                    color = glow,
                                )
                        }
                        Row(
                            Modifier.prismatic(glass?.sky),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconButton(
                                onClick = { text = (keep - 1).coerceAtLeast(minKeep).toString() },
                                enabled = keep > minKeep,
                            ) {
                                Text(
                                    "−",
                                    Modifier.semantics { contentDescription = "减少保留条数" },
                                    fontSize = 22.sp,
                                    color = if (keep > minKeep) Color.White else glow.copy(.41f),
                                )
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                value = text,
                                onValueChange = { v ->
                                    if (v.length <= 8 && v.all { it in '0'..'9' }) text = v
                                },
                                singleLine = true,
                                modifier =
                                    Modifier.width(if (large) 60.dp else 53.dp)
                                        .padding(vertical = 9.dp)
                                        .semantics { contentDescription = "原样保留的消息条数" },
                                textStyle =
                                    MaterialTheme.typography.titleMedium.copy(
                                        textAlign = TextAlign.Center,
                                        color = Color.White,
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                cursorBrush = SolidColor(glow),
                                keyboardOptions =
                                    KeyboardOptions(keyboardType = KeyboardType.Number),
                            )
                            IconButton(
                                onClick = { text = (keep + 1).coerceAtMost(maxKeep).toString() },
                                enabled = keep < maxKeep,
                            ) {
                                Text(
                                    "＋",
                                    Modifier.semantics { contentDescription = "增加保留条数" },
                                    fontSize = 21.sp,
                                    color = if (keep < maxKeep) Color.White else glow.copy(.41f),
                                )
                            }
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                        val cut = size.width * (1f - keepFraction)
                        val h = size.height * .39f
                        drawLine(
                            Color(0xFF6995F4),
                            Offset(0f, h),
                            Offset(cut, h),
                            1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            gild,
                            Offset(cut, h),
                            Offset(size.width, h),
                            1.6.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        fourStar(Offset(cut, h), 4.2.dp.toPx(), Color.White, glow = gild)
                    }
                    val status = warning ?: if (window.requiredTail > 0) "待处理的工具保留原文" else null
                    if (large && warning == null)
                        Text(
                            "摘要 ${plan.summarized} 条，原文 ${plan.kept} 条",
                            color = glow,
                            fontSize = 13.sp,
                        )
                    if (status != null)
                        Text(
                            status,
                            color = if (warning != null) gild else glow,
                            fontSize = 13.sp,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    Row(
                        Modifier.fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clip(CircleShape)
                            .clickable { more = !more }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (note.isBlank()) "附加说明" else "编辑附加说明",
                            Modifier.weight(1f),
                            color = glow,
                            fontSize = 14.sp,
                        )
                        Text(if (more) "收起  −" else "展开  ＋", color = glow, fontSize = 13.sp)
                    }
                    if (more) {
                        androidx.compose.foundation.text.BasicTextField(
                            value = note,
                            onValueChange = { note = it },
                            modifier =
                                Modifier.fillMaxWidth()
                                    .prismatic(glass?.sky, radius = 20.dp)
                                    .padding(14.dp)
                                    .semantics { contentDescription = "指定要保留或关注的内容" },
                            textStyle =
                                MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                            cursorBrush = SolidColor(Color.White),
                            maxLines = 4,
                            minLines = 2,
                            decorationBox = { inner ->
                                if (note.isBlank())
                                    Text("指定要保留或关注的内容", fontSize = 14.sp, color = glow.copy(.73f))
                                inner()
                            },
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.prismatic(glass?.sky)
                        .clickable(onClick = onDismiss, role = Role.Button)
                        .padding(horizontal = 22.dp)
                        .heightIn(min = 50.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("取消", color = Color.White, fontSize = 15.sp)
                }
                Row(
                    Modifier.weight(1f)
                        .prismatic(glass?.sky, bright = warning == null)
                        .clickable(enabled = warning == null, role = Role.Button) {
                            onConfirm(note, window.rawTail(keep))
                        }
                        .heightIn(min = 50.dp)
                        .testTag("chat.compression.confirm"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!large)
                        Canvas(Modifier.size(22.dp)) {
                            fourStar(center, size.width * .32f, Color.White, glow = glow)
                        }
                    Text(
                        "开始压缩",
                        modifier = Modifier.padding(horizontal = 6.dp),
                        fontSize = 16.sp,
                        color = if (warning == null) Color.White else glow.copy(.58f),
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

private val glow = Color(0xFFC0D8FF)
private val gild = Color(0xFFFFDBA7)
private val marine = Color(0xFF091633)

private fun opalEdge() =
    Brush.linearGradient(
        0f to Color.White.copy(.69f),
        .24f to glow.copy(.36f),
        .55f to Color(0x404982DC),
        .86f to Color(0x99CDDBFF),
        1f to Color(0x44114597),
    )

private fun Modifier.prismatic(
    sky: ImageBitmap?,
    radius: Dp = 48.dp,
    bright: Boolean = false,
): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape)
        .drawWithCache {
            val h = size.height
            val w = size.width
            val border =
                Brush.verticalGradient(
                    listOf(Color.White.copy(.21f), Color.Transparent, glow.copy(.08f))
                )
            val body =
                if (bright)
                    Brush.linearGradient(
                        listOf(Color(0xFF327CE4), Color(0xFF354FB6), Color(0xFF5865C9))
                    )
                else
                    Brush.linearGradient(
                        listOf(Color(0xff263B65), Color(0xff15244A), Color(0xff1B2E54))
                    )
            val spot =
                Brush.radialGradient(
                    listOf(glow.copy(if (bright) .4f else .18f), Color.Transparent),
                    Offset(w * .27f, h * 1.44f),
                    h * 1.02f,
                )
            val ridge =
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color.White.copy(.54f), Color.Transparent),
                    w * .08f,
                    w * .72f,
                )
            // Sample the same nebula at a succession of tighter apertures.
            // The inset bands bend the cloudy detail over the shoulder of the glass.
            val apertures =
                if (sky == null) emptyList()
                else
                    listOf(0f, .034f, .078f, .14f).map { fraction ->
                        val inset = fraction * h
                        val radiusPx = minOf(radius.toPx(), h / 2f, w / 2f)
                        Path().apply {
                            addRoundRect(
                                RoundRect(
                                    Rect(inset, inset, w - inset, h - inset),
                                    CornerRadius((radiusPx - inset).coerceAtLeast(0f)),
                                )
                            )
                        }
                    }
            onDrawBehind {
                drawRect(body)
                if (sky != null) {
                    apertures.forEachIndexed { i, path ->
                        val zoom = 1.18f - .059f * i
                        val projection =
                            IntSize(
                                (w * zoom).toInt().coerceAtLeast(1),
                                (h * zoom).toInt().coerceAtLeast(1),
                            )
                        clipPath(path) {
                            drawRect(body)
                            drawImage(
                                sky,
                                srcOffset = IntOffset(0, sky.height / 4),
                                srcSize = IntSize(sky.width, sky.height / 2),
                                dstOffset =
                                    IntOffset(
                                        ((w - projection.width) * .5f).toInt(),
                                        ((h - projection.height) * .5f).toInt(),
                                    ),
                                dstSize = projection,
                                alpha = (.44f - .085f * i),
                            )
                        }
                    }
                }
                drawRect(spot)
                drawRect(border)
                drawLine(
                    ridge,
                    Offset(0f, .8.dp.toPx()),
                    Offset(size.width, .8.dp.toPx()),
                    1.dp.toPx(),
                )
            }
        }
        .border(.8.dp, opalEdge(), shape)
}
