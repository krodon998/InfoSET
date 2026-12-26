package me.rerere.rikkahub.ui.components.ai

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.roundToInt
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

/** One glass control surface. The host supplies the actual composer width and recording origin. */
@Composable
internal fun CompressionControls(
    window: CompressionWindow,
    usage: Float?,
    busy: Boolean,
    modifier: Modifier,
    backdrop: GraphicsLayer?,
    origin: Offset,
    onFraction: (Float) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
    tokenLabel: String? = null,
    defaultKeep: Int? = null,
) {
    val colors = MaterialTheme.colorScheme
    val ink = colors.onSurface
    val night = colors.surface.luminance() < .42f
    val env = Infoset.env
    val still = env.reducedMotion || env.lowGpu || env.thermalSevere || !env.active
    val soft = ink.copy(.74f)
    val maxCount = window.plan(window.requiredTail).summarized
    val preferred = defaultKeep?.let { keep ->
        val plan = window.plan(window.rawTail(keep.coerceIn(0, (window.count - 1).coerceAtLeast(0))))
        plan.summarized.takeIf { plan.enabled && plan.summarized > 0 }
    } ?: maxCount
    var text by rememberSaveable(maxCount, defaultKeep) { mutableStateOf(preferred.toString()) }
    var note by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    val count = text.toIntOrNull() ?: 0
    val tail = window.rawTail((window.count - count).coerceAtLeast(0))
    val plan = window.plan(tail)
    val warning =
        when {
            busy -> "本轮结束后可以压缩"
            text.isEmpty() -> "填入压缩条数"
            window.count == 0 -> "还没有新消息可压缩"
            !window.ready -> "先处理等待确认的工具"
            count > maxCount -> "最多压缩 $maxCount 条，待处理工具保留原文"
            !plan.enabled || count < 1 -> "至少压缩一条消息"
            else -> null
        }
    val fraction = plan.kept.toFloat() / window.count.coerceAtLeast(1)
    val change by rememberUpdatedState(onFraction)
    LaunchedEffect(fraction) { change(fraction) }
    val split by
        animateFloatAsState(
            fraction,
            if (still) snap() else spring(.88f, 370f),
            label = "Original messages",
        )
    val load = usage?.takeIf { it.isFinite() && it >= 0f }?.let { "${(it*100).roundToInt()}%" }
    val focus = LocalFocusManager.current
    val fontScale = LocalDensity.current.fontScale
    var at by remember { mutableStateOf(Offset.Zero) }
    var contact by remember { mutableStateOf(Offset.Zero) }
    var pressed by remember { mutableStateOf(false) }
    val force =
        animateFloatAsState(
            if (pressed && !still) 1f else 0f,
            spring(.75f, 555f),
            label = "Control pressure",
        )
    val shape = RoundedCornerShape(27.dp)
    BoxWithConstraints(
        modifier
            .widthIn(max = 320.dp)
            .fillMaxWidth()
            .testTag("chat.compression.inline")
            .semantics { paneTitle = "压缩历史" }
            .onGloballyPositioned { at = it.positionInRoot() }
            .shadow(10.dp, shape, ambientColor = Color(0x442a3947), spotColor = Color(0x66313f51))
            .clip(shape)
            .pointerInput(still) {
                if (!still)
                    awaitEachGesture {
                        val first =
                            awaitFirstDown(
                                requireUnconsumed = false,
                                pass = PointerEventPass.Initial,
                            )
                        contact = first.position
                        pressed = true
                        try {
                            do {
                                val pointer =
                                    awaitPointerEvent(PointerEventPass.Initial)
                                        .changes
                                        .firstOrNull { it.id == first.id } ?: break
                                contact = pointer.position
                            } while (pointer.pressed)
                        } finally {
                            pressed = false
                        }
                    }
            }
    ) {
        val barWidth = maxWidth
        val stacked =
            maxWidth.value <
                fontScale *
                    (190 + 5 * (plan.kept.toString().length + plan.summarized.toString().length)) +
                    44
        val rail = rememberScrollState()
        val wash = if (night) Color(0xff202632) else Color(0xfff9fafc)
        if (backdrop != null && !still) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer {
                        renderEffect = BlurEffect(4.dp.toPx(), 4.dp.toPx(), TileMode.Clamp)
                    }
                    .drawBehind {
                        val delta = at - origin
                        val p = force.value
                        withTransform({
                            scale(1.052f + .038f * p, 1.15f + .055f * p, center)
                            translate(-delta.x, -delta.y)
                        }) {
                            drawLayer(backdrop)
                        }
                    }
            )
        }
        Box(
            Modifier.matchParentSize().drawWithCache {
                val rim =
                    Brush.linearGradient(
                        listOf(
                            Color.White,
                            Color(0x5594a4b4),
                            Color.White,
                            Color(0x33727e93),
                            Color.White,
                        )
                    )
                val fold =
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(.24f),
                            Color.Transparent,
                            Color.Transparent,
                            Color(0x20374868),
                            Color.White.copy(.20f),
                        )
                    )
                val w = 1.dp.toPx()
                val curve = CornerRadius(minOf(27.dp.toPx(), size.height / 2))
                val inner =
                    Path().apply {
                        if (size.minDimension > 8 * w)
                            addRoundRect(
                                RoundRect(
                                    Rect(Offset.Zero, size).deflate(3.5f * w),
                                    CornerRadius(curve.x - 3.5f * w),
                                )
                            )
                    }
                onDrawBehind {
                    val p = force.value.coerceIn(0f, 1f)
                    if (backdrop != null && !still) {
                        clipPath(inner, ClipOp.Difference) {
                            withTransform({
                                scale(1.13f + .03f * p, 1.55f, center)
                                translate(origin.x - at.x, origin.y - at.y)
                            }) {
                                drawLayer(backdrop)
                            }
                        }
                    }
                    drawRect(
                        wash,
                        alpha = if (still || backdrop == null) .955f else if (night) .76f else .8f,
                    )
                    drawRoundRect(wash.copy(.41f), cornerRadius = curve, style = Stroke(7.1f * w))
                    drawRect(fold, alpha = if (night) .35f else .55f)
                    drawRoundRect(
                        rim,
                        cornerRadius = curve,
                        alpha = if (night) .34f else .9f,
                        style = Stroke(2.2f * w),
                    )
                    if (p > .002f) {
                        drawCircle(
                            Brush.radialGradient(
                                listOf(Color.White.copy(.5f), Color.Transparent),
                                contact,
                                62 * w,
                            ),
                            62 * w,
                            contact,
                            alpha = p * (if (night) .38f else .92f),
                        )
                        drawRoundRect(
                            Brush.radialGradient(
                                listOf(Color.White, Color.Transparent),
                                contact,
                                74 * w,
                            ),
                            cornerRadius = curve,
                            alpha = p,
                            style = Stroke(4 * w),
                        )
                    }
                }
            }
        )
        Column(
            Modifier.fillMaxWidth().verticalScroll(rail).padding(horizontal = 7.dp, vertical = 5.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "压缩历史",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = ink,
                    )
                    if (load != null) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            load,
                            Modifier.semantics { contentDescription = "上次上下文用量 $load" },
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = soft,
                        )
                    }
                }
                if (!stacked) Amount(plan, ink, soft, tokenLabel)
            }
            if (stacked) Box(Modifier.padding(horizontal = 12.dp)) {
                Amount(plan, ink, soft, tokenLabel)
            }
            if (more)
                BasicTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier =
                        Modifier.fillMaxWidth()
                            .semantics { contentDescription = "附加说明" }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = ink),
                    cursorBrush = SolidColor(ink),
                    maxLines = 3,
                    decorationBox = { inner ->
                        Box {
                            if (note.isEmpty())
                                Text(
                                    "希望摘要保留的细节",
                                    color = soft,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            inner()
                        }
                    },
                )
            val hint = warning ?: "压缩 ${plan.summarized} 条 · 保留原文 ${plan.kept} 条"
            Text(
                    hint,
                    Modifier.padding(horizontal = 12.dp, vertical = 2.dp).semantics {
                        liveRegion = LiveRegionMode.Polite
                    },
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = if (warning == null || busy) soft else colors.error,
                )
            Canvas(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(8.dp)) {
                val start = Offset(0f, center.y)
                val end = Offset(size.width, center.y)
                val cut = Offset(size.width * (1f - split.coerceIn(0f, 1f)), center.y)
                drawLine(ink.copy(.18f), start, end, .7.dp.toPx(), StrokeCap.Round)
                if (split > 0f) drawLine(soft, cut, end, 1.1.dp.toPx(), StrokeCap.Round)
                drawCircle(ink, 1.7.dp.toPx(), cut)
            }
            val totalWidth = ((window.count.toString().length + 1) * 8 * fontScale).dp
            val step = ((barWidth - 14.dp - 39.dp - totalWidth) / 5).coerceIn(44.dp, 48.dp)
            val wrap = barWidth < 273.dp + totalWidth || fontScale > 1.15f || window.count > 999
            @Composable
            fun navigation() {
                GlassAction(ControlGlyph.Close, ink, step) {
                    focus.clearFocus()
                    onDismiss()
                }
                GlassAction(
                    ControlGlyph.Note,
                    if (more || note.isNotBlank()) colors.primary else soft,
                    step,
                    active = more || note.isNotBlank(),
                ) {
                    focus.clearFocus()
                    more = !more
                }
            }
            @Composable
            fun number() {
                GlassAction(ControlGlyph.Minus, ink, step, count > 1) {
                    text = (count - 1).coerceAtLeast(1).toString()
                }
                BasicTextField(
                    value = text,
                    onValueChange = { v ->
                        if (v.length <= 8 && v.all { it in '0'..'9' }) text = v
                    },
                    singleLine = true,
                    modifier =
                        Modifier.width(
                                if (wrap) 70.dp
                                else (barWidth - 14.dp - step * 5 - totalWidth).coerceIn(39.dp, 62.dp)
                            )
                            .padding(vertical = 10.dp)
                            .semantics { contentDescription = "要压缩的消息条数" },
                    textStyle =
                        MaterialTheme.typography.titleMedium.copy(
                            textAlign = TextAlign.Center,
                            color = ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = if (fontScale > 1.25f) 14.sp else 16.sp,
                        ),
                    cursorBrush = SolidColor(ink),
                    keyboardOptions =
                        KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                    keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
                )
                Text("/${window.count}", color = soft, style = MaterialTheme.typography.labelMedium)
                GlassAction(ControlGlyph.Plus, ink, step, count < maxCount) {
                    text = (count + 1).coerceAtMost(maxCount).toString()
                }
            }
            @Composable
            fun submit() {
                GlassAction(ControlGlyph.Check, ink, step, warning == null && !submitted) {
                    if (!submitted && warning == null) {
                        submitted = true
                        focus.clearFocus()
                        onConfirm(note, tail)
                    }
                }
            }
            val track =
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = (barWidth - 14.dp).coerceAtLeast(0.dp))
            if (wrap)
                Row(
                    track,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    number()
                }
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .widthIn(min = (barWidth - 14.dp).coerceAtLeast(0.dp)),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                navigation()
                if (!wrap) number()
                submit()
            }
        }
    }
}

@Composable
private fun Amount(plan: CompressionPlan, ink: Color, soft: Color, tokenLabel: String?) {
    if (tokenLabel != null) {
        Text(tokenLabel, fontSize = 12.sp, lineHeight = 17.sp, color = soft,
            modifier = Modifier.semantics { contentDescription = "上下文用量与上限 $tokenLabel" })
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("摘要 ${plan.summarized}", fontSize = 12.sp, lineHeight = 17.sp, color = soft)
        Text("  ·  ", fontSize = 11.sp, lineHeight = 16.sp, color = soft)
        Text("保留 ${plan.kept} 条", fontSize = 12.sp, lineHeight = 17.sp, color = ink)
    }
}

private enum class ControlGlyph(val label: String) {
    Close("取消压缩"),
    Note("附加说明"),
    Minus("减少压缩条数"),
    Plus("增加压缩条数"),
    Check("开始压缩"),
}

@Composable
private fun GlassAction(
    glyph: ControlGlyph,
    ink: Color,
    step: Dp,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val confirm = glyph == ControlGlyph.Check
    val tone =
        if (confirm) MaterialTheme.colorScheme.surface else ink.copy(if (enabled) 1f else .32f)
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val latestClick by rememberUpdatedState(onClick)
    val canRepeat = glyph == ControlGlyph.Minus || glyph == ControlGlyph.Plus
    var repeating by remember(glyph) { mutableStateOf(false) }
    LaunchedEffect(pressed, enabled, repeating) {
        if (!pressed || !enabled) repeating = false
        else if (repeating) while (true) {
            kotlinx.coroutines.delay(76)
            latestClick()
        }
    }
    val depth by
        animateFloatAsState(if (pressed) 1f else 0f, spring(.77f, 650f), label = "Glass key")
    Box(
        contentAlignment = Alignment.Center,
        modifier =
            Modifier.size(step)
                .clip(CircleShape)
                .combinedClickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = onClick,
                    onLongClick = if (canRepeat) ({
                        latestClick()
                        repeating = true
                    }) else null,
                    interactionSource = source,
                    indication = null,
                )
                .graphicsLayer {
                    scaleX = 1f - depth * .082f
                    scaleY = scaleX
                }
                .background(ink.copy(.072f * depth.coerceIn(0f, 1f)), CircleShape)
                .then(if (confirm) Modifier.testTag("chat.compression.confirm") else Modifier)
                .semantics {
                    contentDescription = glyph.label
                    if (glyph == ControlGlyph.Note) selected = active
                },
    ) {
        Canvas(
            Modifier.size(36.dp)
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
                ControlGlyph.Close -> {
                    line(13f, 13f, 27f, 27f)
                    line(13f, 27f, 27f, 13f)
                }
                ControlGlyph.Note -> {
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
                ControlGlyph.Plus,
                ControlGlyph.Minus -> {
                    line(13f, 20f, 27f, 20f)
                    if (glyph == ControlGlyph.Plus) line(20f, 13f, 20f, 27f)
                }
                ControlGlyph.Check -> {
                    line(12f, 20f, 18f, 26f)
                    line(18f, 26f, 28.5f, 14.5f)
                }
            }
        }
    }
}
