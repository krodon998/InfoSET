package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import kotlin.math.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingProgressEntity
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.ui.pages.software.visual.*

/** Root coordinates include the lazy parent's scroll offset, never its clipping rectangle. */
internal fun LayoutCoordinates.jacketBounds() = Rect(positionInRoot(), size.toSize())

internal data class JacketPose(val center: Offset, val width: Float, val pitch: Float)

internal fun jacketPose(from: Rect, to: Rect, fraction: Float): JacketPose {
    val t = fraction.coerceIn(0f, 1f)
    val lift = 4f * t * (1f - t)
    val peak = min(from.width * .28f, (from.center - to.center).getDistance() * .21f)
    return JacketPose(
        from.center + (to.center - from.center) * t - Offset(0f, lift * peak),
        mix(from.width, to.width, t),
        (if (to.center.x < from.center.x) 1f else -1f) * 15f * lift,
    )
}

internal fun liftFraction(start: Float, dy: Float, distance: Float): Float =
    (start - dy / distance.coerceAtLeast(1f)).coerceIn(0f, 1f)

/**
 * The same progress controls the jacket, paper and detail text. Reversals never start a new route.
 */
@Stable
internal class BookLift(
    private val scope: CoroutineScope,
    val quiet: Boolean,
    val clock: State<Float>,
) {
    var id by mutableStateOf<String?>(null)
        private set

    var source by mutableStateOf(Rect.Zero)
        private set

    var progress by mutableFloatStateOf(0f)
        private set

    var placed by mutableStateOf(false)
    private var job: Job? = null

    fun take(book: String, bounds: Rect) {
        if (id != null || bounds.width <= 0f) return
        source = bounds
        id = book
        placed = false
        progress = 0f
    }

    fun trackSource(book: String, bounds: Rect) {
        if (id == book && bounds.width > 0f) source = bounds
    }

    fun drag(delta: Float, distance: Float) {
        if (id == null || quiet) return
        job?.cancel()
        progress = liftFraction(progress, delta, distance)
    }

    fun release(speedY: Float, distance: Float) {
        val velocity = (-speedY / distance.coerceAtLeast(1f)).coerceIn(-4f, 4f)
        settle(projectedLift(progress, velocity), velocity)
    }

    fun settle(expand: Boolean, velocity: Float = 0f) {
        job?.cancel()
        val end = if (expand) 1f else 0f
        if (quiet || progress == end) {
            progress = end
            if (!expand) id = null
            return
        }
        job =
            scope.launch {
                animate(
                    progress,
                    end,
                    initialVelocity = velocity,
                    animationSpec = InfosetMotion.share(.001f),
                ) { value, _ ->
                    progress = value.coerceIn(0f, 1f)
                }
                progress = end
                if (!expand) id = null
            }
    }
}

internal fun projectedLift(fraction: Float, velocity: Float) =
    fraction + velocity.coerceIn(-4f, 4f) * .10f >= .5f

private const val JACKET_RATIO = 77f / 106f

/** Same ID, angular phase and foil at all three scales. Text is measured once per physical size. */
@Composable
internal fun JacketArt(book: ReadingItemEntity, clock: State<Float>, modifier: Modifier) {
    val ink = Color(0xFFFFDB9B)
    val style =
        remember(book.seriesId, book.readingItemId) { binding(book.readingItemId, book.seriesId) }
    val dye = style.cloth
    val phase = book.readingItemId.hashCode().ushr(12) % 100 * .063f
    val measure = rememberTextMeasurer()
    Box(
        modifier
            .aspectRatio(JACKET_RATIO)
            .graphicsLayer {
                shadowElevation = size.width * .044f
                shape = RoundedCornerShape(2, 7, 7, 2)
                clip = true
            }
            .background(Brush.linearGradient(listOf(Color(0xFF0D1B36), dye, Color(0xFF071225))))
            .then(
                Modifier.drawWithCache {
                    val w = size.width
                    val h = size.height
                    val text =
                        measure.measure(
                            book.title,
                            style =
                                TextStyle(
                                    fontFamily = FontFamily.Serif,
                                    fontSize = (w * .107f).toSp(),
                                    lineHeight = (w * .135f).toSp(),
                                    color = Color(0xFFFFF0CC),
                                ),
                            constraints = Constraints(maxWidth = (.75f * w).roundToInt()),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    val binding =
                        Brush.horizontalGradient(
                            listOf(
                                Color.Black.copy(.57f),
                                Color.White.copy(.21f),
                                Color.Transparent,
                            ),
                            0f,
                            .14f * w,
                        )
                    onDrawBehind {
                        drawRect(binding)
                        val inset = w * .076f
                        val pole = Offset(w * .53f, h * .665f)
                        drawRect(
                            ink,
                            Offset(inset, inset),
                            Size(w - 2f * inset, h - 2f * inset),
                            alpha = .63f,
                            style = Stroke(w * .006f),
                        )
                        for (j in 0..60) {
                            val pos =
                                pole +
                                    Offset(cos(j * 2.4f + phase), sin(j * 2.4f + phase) * .88f) *
                                        sqrt(j / 61f) *
                                        w *
                                        .36f
                            drawCircle(ink, w * .006f, pos, alpha = .68f)
                        }
                        imprint(style, pole, w * .307f, clock.value * .28f + phase)
                        repeat(14) { i ->
                            val x = w * (.124f + i * .057f)
                            drawLine(
                                ink,
                                Offset(x, .897f * h),
                                Offset(x, h * (if (i % 3 == 0) .925f else .914f)),
                                w * .003f,
                                alpha = .82f,
                            )
                        }
                        drawLine(
                            ink,
                            Offset(w * .11f, .099f * h),
                            Offset(w * .11f, h * .901f),
                            w * .003f,
                            alpha = .6f,
                        )
                        fourStar(Offset(center.x, inset), w * .055f, ink)
                        drawText(text, topLeft = Offset(w * .142f, w * .168f))
                        if (book.favorite)
                            drawLine(
                                ink,
                                Offset(.825f * w, 0f),
                                Offset(.825f * w, w * .14f),
                                w * .048f,
                            )
                    }
                }
            )
    )
}

@Composable
internal fun LiftSource(
    book: ReadingItemEntity,
    lift: BookLift,
    modifier: Modifier,
    enabled: Boolean = true,
    pullToExpand: Boolean = false,
) {
    var coords by remember(book.readingItemId) { mutableStateOf<LayoutCoordinates?>(null) }
    fun take() {
        coords?.takeIf { it.isAttached }?.let { lift.take(book.readingItemId, it.jacketBounds()) }
    }
    // The cover grid keeps vertical drags for list scrolling. Only the small jacket on
    // the standing shelf can be pulled up directly.
    val pull =
        if (!pullToExpand || !enabled || lift.quiet) Modifier
        else
            Modifier.pointerInput(lift, book.readingItemId) {
                val distance = 128.dp.toPx()
                val tracker = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        take()
                    },
                    onDragCancel = { lift.settle(false) },
                    onDragEnd = { lift.release(tracker.calculateVelocity().y, distance) },
                ) { change, delta ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    lift.drag(delta, distance)
                }
            }
    JacketArt(
        book,
        lift.clock,
        modifier
            .onGloballyPositioned {
                coords = it
                lift.trackSource(book.readingItemId, it.jacketBounds())
            }
            .then(pull)
            .testTag("reading.cover." + book.readingItemId)
            .semantics { contentDescription = book.title }
            .graphicsLayer { alpha = if (lift.id == book.readingItemId && lift.placed) 0f else 1f }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = "展开书籍详情") {
                take()
                lift.settle(true)
            },
    )
}

@Composable
internal fun JacketDetails(
    lift: BookLift,
    book: ReadingItemEntity,
    series: String?,
    marks: List<ReadingProgressEntity>,
    actor: String,
    read: () -> Unit,
) {
    val p = Infoset.palette
    var target by remember(book.readingItemId) { mutableStateOf(Rect.Zero) }
    fun close() = lift.settle(false)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .semantics { paneTitle = "书籍详情" }
            .testTag("reading.detail." + book.readingItemId)
            .clickable(
                interactionSource = null,
                indication = null,
                onClickLabel = "放回书架",
                onClick = ::close,
            )
            .pointerInput(lift) {
                if (lift.quiet) return@pointerInput
                val distance = minOf(size.height * .45f, 220.dp.toPx())
                var origin = 0f
                val tracker = VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        origin = lift.progress
                        lift.drag(0f, distance)
                    },
                    onDragCancel = { lift.settle(origin >= .5f) },
                    onDragEnd = { lift.release(tracker.calculateVelocity().y, distance) },
                ) { change, dy ->
                    tracker.addPosition(change.uptimeMillis, change.position)
                    change.consume()
                    lift.drag(dy, distance)
                }
            }
    ) {
        val wide = maxWidth >= 620.dp || (maxHeight < 416.dp && maxWidth > maxHeight)
        val width =
            if (wide) minOf(maxWidth * .39f, maxHeight * .66f, 295.dp)
            else minOf(maxWidth * .68f, maxHeight * .37f, 284.dp)
        Box(
            Modifier.matchParentSize()
                .graphicsLayer { alpha = window(lift.progress, 0f, .68f) }
                .background(p.base)
                .drawBehind {
                    val at =
                        Offset(
                            size.width * (if (wide) .74f else .5f),
                            size.height * (if (wide) .5f else .29f),
                        )
                    val r = width.toPx()
                    halo(at, r * 1.24f, p.accent, .17f)
                    for (i in 0..3) drawCircle(
                        p.accent,
                        r * (.72f + i * .062f),
                        at,
                        alpha = .15f,
                        style = Stroke(.55.dp.toPx()),
                    )
                    repeat(96) { i ->
                        val theta = i * TAU / 96f
                        val ray = Offset(cos(theta), sin(theta)) * r
                        drawLine(
                            p.gold,
                            at + ray * .865f,
                            at + ray * (if (i % 6 == 0) .906f else .882f),
                            .72.dp.toPx(),
                            alpha = .68f,
                        )
                        if (i % 12 == 0) fourStar(at + ray * .866f, 4.dp.toPx(), p.gold)
                    }
                }
        )
        val readable by remember(lift) { derivedStateOf { lift.progress >= .96f } }
        val details: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxWidth()
                    .graphicsLayer {
                        val amount = window(lift.progress, .68f, .98f)
                        alpha = amount
                        translationY = if (lift.quiet) 0f else 18.dp.toPx() * (1f - amount)
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    book.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontFamily = FontFamily.Serif,
                    color = p.ink,
                )
                Text(
                    listOfNotNull(
                            series,
                            book.author,
                            book.sourceKind.uppercase(),
                            "v" + book.documentVersion,
                        )
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = p.ink2,
                )
                val mine = marks.find { it.actorId == INFOSET_USER_ACTOR_ID }
                val other = marks.find { it.actorId == actor }
                fun label(mark: ReadingProgressEntity?) =
                    mark?.let { "${(it.progress*100).toInt()}%" } ?: "未读"
                Text("我  " + label(mine) + "     Aire  " + label(other), color = p.ink)
                Button(
                    onClick = read,
                    enabled = readable,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = p.accent,
                            contentColor = p.base,
                        ),
                    modifier =
                        Modifier.widthIn(min = 150.dp)
                            .heightIn(min = 48.dp)
                            .testTag("reading.open." + book.readingItemId),
                ) {
                    Text(if (mine == null) "开始读" else "继续读")
                }
            }
        }
        val jacket: @Composable () -> Unit = {
            // Measure the stationary slot, never the transformed jacket itself.
            Box(
                Modifier.width(width).aspectRatio(JACKET_RATIO).onGloballyPositioned {
                    target = it.jacketBounds()
                    lift.placed = true
                }
            ) {
                JacketArt(
                    book,
                    lift.clock,
                    Modifier.fillMaxSize()
                        .graphicsLayer {
                            if (target.width > 0f) {
                                val pose = jacketPose(lift.source, target, lift.progress)
                                val shift = pose.center - target.center
                                translationX = shift.x
                                translationY = shift.y
                                scaleX = pose.width / target.width
                                scaleY = scaleX
                                rotationY = if (lift.quiet) 0f else pose.pitch
                                cameraDistance = 18f * density
                            } else alpha = 0f
                        }
                        .clickable(enabled = readable, onClickLabel = "打开阅读", onClick = read),
                )
            }
        }
        if (wide)
            Row(
                Modifier.fillMaxSize().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { details() }
                jacket()
            }
        else
            Column(
                Modifier.fillMaxSize().padding(top = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Draw the book above the textual panel while both occupy the same path.
                Box(Modifier.zIndex(1f)) { jacket() }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { details() }
            }
    }
}
