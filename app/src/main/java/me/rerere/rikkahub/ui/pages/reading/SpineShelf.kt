package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlin.math.*
import kotlinx.coroutines.*
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.shelfKey
import me.rerere.rikkahub.ui.pages.software.visual.*

/**
 * Positions are in units of one closed book's height. The array stays on its shelf. The gap for the
 * open face shrinks as the reader accelerates through the book spines.
 */
internal data class ShelfPose(
    val x: Float,
    val y: Float,
    val depth: Float,
    val yaw: Float,
    val pitch: Float,
    val roll: Float,
)

internal fun shelfPose(distance: Float, fold: Float, motion: Float): ShelfPose {
    val a = abs(distance)
    val edge = window(a, 0f, 1.08f)
    val f = fold.coerceIn(0f, 1f)
    val s = sign(distance)
    val bend = motion.coerceIn(-1f, 1f)
    val focus = 1f - window(a, 0f, 1f)
    val depth = 1f - .108f * edge - .034f * a.coerceAtMost(4f)
    val x = .159f * distance + s * .377f * window(a, 0f, .72f) * (1f - f)
    val y =
        .056f * edge + .009f * a.coerceAtMost(4f) + .023f * f * edge - .052f * f * focus +
            .013f * bend * s * edge
    val side = s * (1.12f + .20f * window(a, 1f, 3f))
    val yaw = mix(.067f, side, edge)
    // Sweep the whole stack to the bound side while scrubbing. No sign flip at the centre.
    val shut = 1.564f
    val wave = window(f, .055f * min(a, 4f), 1f)
    val angle = mix(yaw, shut, wave) + .05f * bend
    return ShelfPose(x, y, depth, angle, -.025f + .054f * edge, -.018f * focus - .048f * bend)
}

internal fun shelfLanding(position: Float, velocity: Float, limit: Int): Int =
    (position + velocity.coerceIn(-12f, 12f) * .215f)
        .roundToInt()
        .coerceIn(0, limit.coerceAtLeast(0))

internal fun shelfSlot(i: Int, count: Int) = ((i % count) + count) % count

private class RowAnchor {
    var coords: LayoutCoordinates? = null
}

@Composable
internal fun SpineShelf(
    books: List<ReadingItemEntity>,
    marks: Map<String, List<ReadingProgressEntity>>,
    editing: Boolean,
    selected: List<String>,
    rail: @Composable (Modifier) -> Unit,
    lift: BookLift,
    hold: (String) -> Unit,
    tap: (ReadingItemEntity, Rect) -> Unit,
    labels: Map<String, String> = emptyMap(),
    tray: Boolean = false,
) {
    if (books.isEmpty()) return
    val p = Infoset.palette
    val quiet = lift.quiet
    val longPress = rememberUpdatedState(hold)
    val latestBooks = rememberUpdatedState(books)
    val last = books.lastIndex
    val ids = remember(books, tray) { books.map { if (tray) it.readingItemId else it.shelfKey } }
    var chosen by rememberSaveable { mutableStateOf(ids.first()) }
    val scope = rememberCoroutineScope()
    val start = remember(ids) { ids.indexOf(chosen).coerceAtLeast(0) }
    val cyclic = last >= 5
    fun slot(i: Int) = if (cyclic) shelfSlot(i, ids.size) else i.coerceIn(0, last)
    fun bounds(v: Float) = if (cyclic) v else v.coerceIn(0f, last.toFloat())
    var pos by remember(ids) { mutableFloatStateOf(start.toFloat()) }
    var settle by remember(ids) { mutableStateOf<Job?>(null) }
    var flick by remember(ids) { mutableFloatStateOf(0f) }
    var hold by remember(ids) { mutableStateOf(false) }
    var inIndex by remember(ids) { mutableStateOf(false) }
    DisposableEffect(ids) { onDispose { settle?.cancel() } }
    val goal = if (quiet) 0f else if (inIndex) 1f else (abs(flick) * .18f).coerceIn(0f, .86f)
    val fold by
        animateFloatAsState(goal, spring(.83f, if (hold) 510f else 185f), label = "binding spread")
    val momentum by
        animateFloatAsState(
            if (quiet) 0f else flick.coerceIn(-5f, 5f) * .20f,
            spring(.8f, 216f),
            label = "binding tilt",
        )
    val nearest = pos.roundToInt()
    val index = slot(nearest)
    val pressure by
        animateFloatAsState(
            if (inIndex && !quiet) 1f else 0f,
            spring(.86f, 370f),
            label = "rim pressure",
        )
    val book = books[index]
    val anchor = remember { RowAnchor() }
    val stamp = remember(book) { VolumeStock(book.readingItemId, book.seriesId) }
    val accent by
        animateColorAsState(
            stamp.binding,
            if (quiet) snap() else tween(380),
            label = "reflected cloth",
        )
    fun go(to: Int, velocity: Float = 0f) {
        settle?.cancel()
        hold = false
        inIndex = false
        val dest = if (cyclic) to else slot(to)
        chosen = ids[slot(dest)]
        if (quiet) {
            pos = slot(dest).toFloat()
            flick = 0f
            return
        }
        settle =
            scope.launch {
                animate(
                    pos,
                    dest.toFloat(),
                    velocity.coerceIn(-11f, 11f),
                    spring(.89f, 118f, .001f),
                ) { v, speed ->
                    pos = bounds(v)
                    flick = speed
                }
                pos = slot(dest).toFloat()
                flick = 0f
            }
    }
    val onSelect = rememberUpdatedState(tap)
    fun choose(i: Int) {
        if (lift.id != null) return
        if (editing) {
            onSelect.value(books[slot(i)], Rect.Zero)
            return
        }
        if (i != nearest || abs(pos - i) > .015f || fold > .1f) {
            go(i)
            return
        }
        anchor.coords
            ?.takeIf { it.isAttached }
            ?.let { onSelect.value(books[slot(i)], it.jacketBounds()) }
    }
    val tick = rememberUpdatedState<(Int) -> Unit> { go(it) }
    val activate = rememberUpdatedState<(Int) -> Unit> { choose(it) }
    val d = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize().testTag("reading.spines")) {
        val width = maxWidth
        val height = maxHeight
        val side = minOf(width * .664f, 402.dp, ((height - 246.dp) / 1.12f).coerceAtLeast(155.dp))
        val unit = with(d) { side.toPx() }
        val step = unit * .412f
        val arrayHeight = side * 1.12f
        val head = ((height - arrayHeight - 218.dp) * .38f).coerceIn(0.dp, 78.dp)
        val range = ceil(width.value / side.value / .32f).toInt().coerceIn(3, 8)
        val begin = if (cyclic) nearest - min(range, last / 2) else max(0, nearest - range)
        val end = if (cyclic) nearest + min(range, last - last / 2) else min(last, nearest + range)
        val progress =
            marks[book.readingItemId].orEmpty().filter {
                it.documentVersion == book.documentVersion
            }
        val mine = progress.find { it.actorId == INFOSET_USER_ACTOR_ID }
        val other = progress.find { it.actorId != INFOSET_USER_ACTOR_ID }
        Canvas(Modifier.fillMaxSize()) {
            val at = Offset(size.width * .5f, head.toPx() + unit * .46f)
            val neutral = lerp(accent, if (p.night) Color(0xff9fa5af) else Color(0xfff3eee2), .76f)
            drawRect(
                Brush.radialGradient(
                    listOf(neutral.copy(if (p.night) .15f else .62f), Color.Transparent),
                    at,
                    unit * .86f,
                )
            )
            drawRect(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    .54f to neutral.copy(.06f),
                    1f to Color.Transparent,
                )
            )
        }
        Column(
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(top = head, bottom = 88.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.fillMaxWidth()
                    .height(arrayHeight)
                    .clipToBounds()
                    .pointerInput(ids, step, lift.id) {
                        if (lift.id != null) return@pointerInput
                        val tracking = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = { _ ->
                                settle?.cancel()
                                hold = true
                                tracking.resetTracking()
                            },
                            onDragCancel = { go(pos.roundToInt()) },
                            onDragEnd = {
                                val speed = -tracking.calculateVelocity().x / step
                                go(
                                    if (cyclic)
                                        (pos + speed.coerceIn(-12f, 12f) * .215f).roundToInt()
                                    else shelfLanding(pos, speed, last),
                                    speed,
                                )
                            },
                        ) { change, dx ->
                            change.consume()
                            tracking.addPosition(change.uptimeMillis, change.position)
                            pos = bounds(pos - dx / step)
                            flick = -dx / step * 46f
                        }
                    }
                    .pointerInput(ids, step, lift.id) {
                        if (lift.id != null) return@pointerInput
                        detectTapGestures(onLongPress = {
                            longPress.value(latestBooks.value[slot(pos.roundToInt())].readingItemId)
                        }) { at ->
                            val hit = (at.x - size.width * .5f) / unit
                            val current = pos.roundToInt()
                            val pick =
                                (if (cyclic)
                                        current - min(5, last / 2)..current +
                                                min(5, last - last / 2)
                                    else max(0, current - 5)..min(last, current + 5))
                                    .minByOrNull {
                                        val pose = shelfPose(it - pos, fold, momentum)
                                        val half =
                                            pose.depth *
                                                (.36f * abs(cos(pose.yaw)) +
                                                    .076f * abs(sin(pose.yaw)))
                                        (abs(pose.x - hit) - half).coerceAtLeast(0f) +
                                            abs(it - pos) * .006f
                                    } ?: return@detectTapGestures
                            activate.value(pick)
                        }
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                rail(
                    Modifier.offset(y = side * .943f)
                        .widthIn(max = 864.dp)
                        .fillMaxWidth()
                        .height(side * .12f)
                        .graphicsLayer { alpha = if (p.night) .24f else .49f }
                )
                for (i in begin..end) key(books[slot(i)].readingItemId) {
                    val item = books[slot(i)]
                    val id = item.readingItemId
                    val pose = shelfPose(i - pos, fold, momentum)
                    val z = abs(i - pos)
                    val x = side * pose.x
                    val extent = side * pose.depth
                    val y = side * (pose.y + .065f)
                    if (abs(x.value) < width.value * .5f + extent.value * .49f) {
                        Box(
                            Modifier.zIndex(10f - z)
                                .offset(x = x, y = y)
                                .size(extent)
                                .testTag("reading.book." + id)
                                .onGloballyPositioned {
                                    if (i == pos.roundToInt()) {
                                        anchor.coords = it
                                        lift.trackSource(id, it.jacketBounds())
                                    }
                                }
                                .semantics {
                                    contentDescription = item.title + " · " + (item.author ?: "佚名")
                                    if (editing) this.selected = id in selected
                                    onClick(
                                        if (editing) "选择" else if (i == nearest) "查看详情" else "移到正中"
                                    ) {
                                        activate.value(i)
                                        true
                                    }
                                }
                        ) {
                            if (id != lift.id || !lift.placed) {
                                SolidVolume(
                                    item,
                                    0f,
                                    Modifier.fillMaxSize()
                                        .graphicsLayer { alpha = 1f - .34f * window(z, .7f, 3.8f) }
                                        .drawWithContent {
                                            if (!quiet && z < 2.7f) {
                                                val floor = size.height * .968f
                                                clipRect(
                                                    top = floor,
                                                    bottom = floor + size.height * .12f,
                                                ) {
                                                    drawIntoCanvas { c ->
                                                        c.saveLayer(
                                                            Rect(
                                                                0f,
                                                                floor,
                                                                size.width,
                                                                floor + size.height * .12f,
                                                            ),
                                                            Paint().apply { alpha = .16f },
                                                        )
                                                        scale(
                                                            1f,
                                                            -.68f,
                                                            Offset(size.width / 2, floor),
                                                        ) {
                                                            this@drawWithContent.drawContent()
                                                        }
                                                        drawRect(
                                                            Brush.verticalGradient(
                                                                listOf(
                                                                    Color.Black,
                                                                    Color.Transparent,
                                                                ),
                                                                floor,
                                                                floor + size.height * .11f,
                                                            ),
                                                            size =
                                                                androidx.compose.ui.geometry.Size(
                                                                    size.width,
                                                                    size.height * 1.12f,
                                                                ),
                                                            blendMode = BlendMode.DstIn,
                                                        )
                                                        c.restore()
                                                    }
                                                }
                                            }
                                            drawContent()
                                        },
                                    true,
                                    pose.yaw,
                                    pose.pitch,
                                    pose.roll,
                                )
                                if (editing && id in selected)
                                    Box(
                                        Modifier.align(Alignment.TopCenter)
                                            .padding(top = 17.dp)
                                            .size(27.dp)
                                            .background(p.ink, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        LeafIcon(LeafGlyph.Save, p.base, 17.dp)
                                    }
                            }
                        }
                    }
                }
            }
            val focus = book.title
            Text(
                focus,
                Modifier.fillMaxWidth()
                    .padding(horizontal = 26.dp)
                    .graphicsLayer {
                        translationX = (nearest - pos) * size.width * .18f
                        alpha = 1f - .43f * window(abs(nearest - pos), .12f, .5f)
                    }
                    .clickable { choose(nearest) },
                color = p.ink,
                fontSize = 25.sp,
                lineHeight = 32.sp,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 20.dp),
            ) {
                Text(
                    book.author?.ifBlank { "佚名" } ?: "佚名",
                    Modifier.widthIn(max = width * .42f),
                    fontSize = 14.sp,
                    color = p.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "   ·   " +
                        (mine?.let { (it.progress * 100).roundToInt().toString() + "%" } ?: "未读"),
                    color = p.ink2,
                    fontSize = 13.sp,
                )
                if (other != null) {
                    Spacer(Modifier.width(10.dp))
                    Canvas(Modifier.size(7.dp)) {
                        drawCircle(p.gold, style = Stroke(1.dp.toPx()))
                        drawCircle(p.gold, 1.dp.toPx())
                    }
                    Text(
                        " " + (other.progress * 100).roundToInt() + "%",
                        fontSize = 13.sp,
                        color = p.ink2,
                        maxLines = 1,
                    )
                }
            }
            book.seriesId?.let(labels::get)?.let { label ->
                Text(label, Modifier.padding(top = 4.dp), color = p.ink2, fontSize = 13.sp)
            }
            Spacer(Modifier.height(24.dp))
            if (last > 0) {
                Row(
                    Modifier.widthIn(max = 410.dp).fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LeafAction(LeafGlyph.Back, "上一本", p.ink, cyclic || index > 0) {
                        go(nearest - 1)
                    }
                    val n = min(last, 42)
                    val colors =
                        remember(ids) {
                            List(n + 1) { i ->
                                val b = books[(last.toFloat() * i / n).roundToInt()]
                                VolumeStock(b.readingItemId, b.seriesId).binding
                            }
                        }
                    Canvas(
                        Modifier.weight(1f)
                            .height(75.dp)
                            .testTag("reading.spine.index")
                            .semantics {
                                contentDescription = "第" + (index + 1) + "本，共" + books.size + "本"
                                progressBarRangeInfo =
                                    ProgressBarRangeInfo(index.toFloat(), 0f..last.toFloat())
                                setProgress {
                                    tick.value(it.roundToInt())
                                    true
                                }
                            }
                            .pointerInput(ids, lift.id) {
                                if (lift.id != null) return@pointerInput
                                detectTapGestures { point ->
                                    tick.value((point.x / size.width * last).roundToInt())
                                }
                            }
                            .pointerInput(ids, lift.id) {
                                if (lift.id != null) return@pointerInput
                                fun seek(x: Float) {
                                    pos = (x / size.width * last).coerceIn(0f, last.toFloat())
                                }
                                detectHorizontalDragGestures(
                                    onDragStart = {
                                        settle?.cancel()
                                        hold = true
                                        inIndex = true
                                        seek(it.x)
                                    },
                                    onDragEnd = { go(pos.roundToInt()) },
                                    onDragCancel = { go(pos.roundToInt()) },
                                ) { change, _ ->
                                    change.consume()
                                    seek(change.position.x)
                                }
                            }
                    ) {
                        val a = size.width / (n + 1)
                        val x = (index + pos - nearest).coerceIn(0f, last.toFloat()) * n / last
                        val w = min(a * .84f, 13.dp.toPx())
                        val floor = center.y + 24.dp.toPx()
                        val radius = androidx.compose.ui.geometry.CornerRadius(1.4.dp.toPx())
                        fun DrawScope.leaves() {
                            for (i in 0..n) {
                                val gap = abs(i - x)
                                val q = a * (i + .5f)
                                val weight = 1f - window(gap, 0f, 1.35f)
                                val h = (39f + 4f * sin(i * 8.13f) + 9f * weight).dp.toPx()
                                val paint = lerp(colors[i], p.sheet, .21f * (1f - weight))
                                val left = q - w * .5f
                                val top = floor - h - 8.dp.toPx() * weight
                                val tint =
                                    Brush.horizontalGradient(
                                        listOf(
                                            lerp(paint, Color.Black, .18f),
                                            lerp(paint, Color.White, .21f),
                                            paint,
                                            lerp(paint, Color.Black, .16f),
                                        ),
                                        left,
                                        left + w,
                                    )
                                drawRoundRect(
                                    tint,
                                    Offset(left, top),
                                    androidx.compose.ui.geometry.Size(w, h),
                                    radius,
                                )
                                val foil =
                                    if (paint.luminance() > .49f) p.abyss.copy(.55f)
                                    else Color.White.copy(.82f)
                                val low = top + h - 5.dp.toPx()
                                drawLine(
                                    foil,
                                    Offset(left + w * .15f, low),
                                    Offset(left + w * .85f, low),
                                    .65.dp.toPx(),
                                )
                                if (w > 6.dp.toPx()) {
                                    drawLine(
                                        foil,
                                        Offset(left + w * .15f, top + 4.dp.toPx()),
                                        Offset(left + w * .85f, top + 4.dp.toPx()),
                                        .55.dp.toPx(),
                                    )
                                    if (i % 2 == 0)
                                        drawCircle(foil, w * .112f, Offset(q, top + h * .46f))
                                    else
                                        drawLine(
                                            foil,
                                            Offset(q, top + h * .24f),
                                            Offset(q, top + h * .55f),
                                            1.dp.toPx(),
                                        )
                                }
                            }
                        }
                        leaves()
                        // Sample the same spines under the moving glass. Refraction vanishes on
                        // release.
                        if (pressure > .005f) {
                            val cx = a * (x + .5f)
                            val origin = Offset(cx, center.y - 3.dp.toPx())
                            val lensWidth = (20.dp.toPx() + w * .9f) * (.64f + .36f * pressure)
                            val lensHeight = 66.dp.toPx() * (.79f + .21f * pressure)
                            val rect =
                                Rect(
                                    origin - Offset(lensWidth / 2, lensHeight / 2),
                                    androidx.compose.ui.geometry.Size(lensWidth, lensHeight),
                                )
                            val path =
                                Path().apply {
                                    addRoundRect(
                                        androidx.compose.ui.geometry.RoundRect(
                                            rect,
                                            androidx.compose.ui.geometry.CornerRadius(
                                                lensWidth * .46f
                                            ),
                                        )
                                    )
                                }
                            clipPath(path) {
                                scale(1f + .38f * pressure, 1f + .12f * pressure, origin) {
                                    leaves()
                                }
                                drawPath(
                                    path,
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color.White.copy(.55f),
                                            Color.Transparent,
                                            Color.Transparent,
                                            p.ink.copy(.1f),
                                            Color.White.copy(.5f),
                                        ),
                                        rect.left,
                                        rect.right,
                                    ),
                                    pressure,
                                )
                            }
                            drawPath(
                                path,
                                Color.White.copy(.86f),
                                pressure,
                                style = Stroke(.93.dp.toPx()),
                            )
                        }
                        drawCircle(p.ink, 1.9.dp.toPx(), Offset(a * (x + .5f), floor + 7.dp.toPx()))
                    }
                    LeafAction(LeafGlyph.Forward, "下一本", p.ink, cyclic || index < last) {
                        go(nearest + 1)
                    }
                }
            }
        }
    }
}
