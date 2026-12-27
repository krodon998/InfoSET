package me.rerere.rikkahub.ui.pages.software

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.time.LocalDate
import java.util.UUID
import kotlin.math.*
import kotlin.random.Random
import kotlinx.coroutines.launch
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Edit03
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.pages.software.visual.GlassPress
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.hairlineGlass
import me.rerere.rikkahub.ui.pages.software.visual.paperGrain

// Mask the list contents only. Padding keeps the last readable line above the disappearing edge.
private fun Modifier.diaryEdges(top: androidx.compose.ui.unit.Dp, bottom: androidx.compose.ui.unit.Dp) =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        if (size.height > 0f) {
            val first = (top.toPx() / size.height).coerceAtMost(.4f)
            val last = (bottom.toPx() / size.height).coerceAtMost(.4f)
            drawRect(Brush.verticalGradient(
                0f to Color.Transparent, first to Color.Black,
                1f - last to Color.Black, 1f to Color.Transparent,
            ), blendMode = BlendMode.DstIn)
        }
    }

private val DiaryOwner.signature get() = if (this == DiaryOwner.AIRE) "Aire" else "隐"

// Gravity gives an absolute, bounded view even on devices without a rotation vector.
@Composable
private fun skyOffset(enabled: Boolean): State<Offset> {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val shift = remember(enabled) { mutableStateOf(Offset.Zero) }
    DisposableEffect(context, enabled, lifecycle) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = if (enabled) sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) else null
        var origin: Offset? = null
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
            override fun onSensorChanged(event: SensorEvent) {
                val current = Offset(-event.values[0], event.values[1])
                val delta = current - (origin ?: current.also { origin = it })
                val target = Offset(delta.x.coerceIn(-3f, 3f), delta.y.coerceIn(-3f, 3f))
                if ((target - shift.value).getDistance() > .035f) shift.value += (target - shift.value) * .15f
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && sensor != null) {
                origin = null
                sensors?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            } else if (event == Lifecycle.Event.ON_PAUSE) sensors?.unregisterListener(listener)
        }
        if (sensor != null) lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); sensors?.unregisterListener(listener) }
    }
    return shift
}

@Composable
private fun curtainBeat(still: Boolean): State<Float> {
    val phase = remember { mutableFloatStateOf(0f) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var active by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, _ -> active = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(active, still) {
        if (active && !still) {
            val start = withFrameNanos { it }
            while (true) {
                withFrameNanos { phase.floatValue = (it - start) / 1e9f }
                kotlinx.coroutines.delay(26)
            }
        }
    }
    return phase
}

internal data class DiaryDrape(val seamX: Float, val shift: Float, val dates: Float, val leaves: Float, val closed: Float)

// Both fabrics share a single zipper. The tie ends at seamX for either hand.
// The lower opening closes as the cloth is drawn across the screen.
internal fun diaryDrape(travel: Float): DiaryDrape {
    val x = if (travel.isFinite()) travel.coerceIn(-1f, 1f) else 0f
    val amount = abs(x)
    fun ease(raw: Float): Float {
        val v = raw.coerceIn(0f, 1f)
        return v * v * (3f - 2f * v)
    }
    val seam = .5f + .47f * x
    return DiaryDrape(seam, seam - if (x >= 0f) .97f else .03f,
        1f - ease(amount / .36f), ease((amount - .23f) / .44f), ease(amount))
}

@Composable
internal fun DiaryCurtain(
    pages: List<DiaryPageView>, today: String, overview: LazyListState, tilt: Boolean, still: Boolean,
    side: Float, open: (DiaryOwner?, UUID?) -> Unit, write: () -> Unit, seamState: MutableFloatState
) {
    val p = Infoset.palette
    val dates = remember(pages, today) { (pages.groupBy { it.day } + mapOf(today to pages.filter { it.day == today })).toSortedMap(reverseOrder()) }
    val haptic = LocalHapticFeedback.current
    val drape = remember(side) { diaryDrape(side) }
    val closed = drape.closed
    val shift = skyOffset(tilt && !still && closed < 1f)
    val phase = curtainBeat(still || closed >= 1f)
    val scope = rememberCoroutineScope()
    val stars = remember(still) { Random(2061).run { List(if (still) 200 else 660) { Triple(nextFloat(), nextFloat(), nextFloat()) } } }
    var apex by seamState
    val seam by animateFloatAsState(apex, if (still) snap() else spring(.82f, 550f), label = "拉链")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().testTag("diary.curtain")) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight.coerceAtLeast(1)
        val rootY = seam + (.998f - seam) * closed
        val hinge = maxHeight * rootY
        Canvas(Modifier.fillMaxSize()) {
            val time = phase.value
            val w = size.width
            val h = size.height
            val top = h * rootY
            val x = w * drape.seamX
            val pole = Offset(x, top)
            drawRect(Brush.verticalGradient(listOf(Color(0xff030618), Color(0xff0b1028), Color(0xff1b3251))))
            if (closed < 1f) {
                val sky = shift.value
                val orbit = Offset(w * .51f, h * .96f) + sky * 3.dp.toPx()
                drawCircle(Brush.radialGradient(listOf(Color(0x556daace), Color.Transparent), orbit, w * .65f), w * .65f, orbit)
                // Faint overlapping, inclined dust lanes sit behind the near, parallax stars.
                rotate(-24f, orbit) {
                    repeat(if (still) 6 else 13) { i ->
                        val center = orbit + Offset(w * (i / 9f - .72f), h * (-.08f + .024f * sin(i * 3.7f)))
                        val tint = if (i % 3 == 1) Color(0x19b9a3ce) else Color(0x1481b8ef)
                        val radius = w * (.14f + .05f * sin(i * 1.7f))
                        drawCircle(Brush.radialGradient(listOf(tint, Color.Transparent), center, radius), radius, center)
                    }
                }
                stars.forEachIndexed { i, (u, v, depth) ->
                    val pt = Offset((u * 1.16f - .08f) * w, h * (.19f + .89f * v)) + sky * ((1f + 6f * depth) * density)
                    if (pt.y >= top) {
                        val a = .35f + .34f * depth + .18f * sin(i * 2.1f + time * (.45f + depth))
                        val glint = when (i % 5) {
                            1 -> Color(0xffffdbb2)
                            2 -> Color(0xffafd6ff)
                            else -> Color.White
                        }
                        if (i % 19 == 0) drawCircle(Brush.radialGradient(listOf(glint.copy(.38f), Color.Transparent),
                            pt, 6f * density), 6f * density, pt)
                        drawCircle(glint.copy(a), (.17f + depth * depth * .88f) * density, pt)
                        if (i % 19 == 0) {
                            drawLine(Color.White.copy(a), pt - Offset(0f, 3f * density), pt + Offset(0f, 3f * density), .52f * density)
                            drawLine(Color.White.copy(a), pt - Offset(2f * density, 0f), pt + Offset(2f * density, 0f), .52f * density)
                        }
                    }
                }
                rotate(-14f, orbit) {
                    repeat(3) { n ->
                        val r = w * (.23f + n * .113f)
                        drawOval(Color.White.copy(.16f), orbit - Offset(r, r * .32f), Size(r * 2, r * .64f), style = Stroke(.55f * density))
                    }
                }
            }
            val pitch = 6.dp.toPx()
            val slide = overview.firstVisibleItemScrollOffset % pitch
            for (sign in listOf(-1, 1)) {
                val ink = if (sign < 0) p.gold else p.accent
                val edge = if (sign < 0) 0f else w
                val wind = if (still) 0f else sin(time * 1.24f + sign) * (1f - closed) * 5.dp.toPx()
                val drop = h - top
                fun border(t: Float): Offset = Offset(
                    x + (edge - x) * (t * t * (.72f + .28f * t)) + wind * sin(t * 3.14159f),
                    top + drop * t
                )
                val hem = Path().apply {
                    moveTo(x, 0f); lineTo(x, top)
                    for (k in 1..48) { val pt = border(k / 48f); lineTo(pt.x, pt.y) }
                }
                val fabric = Path().apply { addPath(hem); lineTo(edge, 0f); close() }
                // Cast the gathered hem's shadow INTO the sky opening, instead of
                // painting a flat outline on the fabric. A shorter opening has softer
                // shadows; the fabric follows the existing zipper coordinate exactly.
                val openness = (drop / h.coerceAtLeast(1f)).coerceIn(0f, 1f)
                if (openness > .002f) {
                    val shadow = Path().apply {
                        moveTo(x, top)
                        val segments = if (still) 16 else 36
                        for (k in 1..segments) {
                            val u = k.toFloat() / segments
                            val pt = border(u)
                            lineTo(pt.x - sign * sin(u * PI.toFloat()) * 13.dp.toPx() * openness, pt.y)
                        }
                        lineTo(edge, h); lineTo(x, top); close()
                    }
                    drawPath(shadow, Brush.horizontalGradient(
                        listOf(Color.Black.copy(.46f), Color.Black.copy(.06f)), min(x, edge), max(x, edge)))
                }
                drawPath(fabric, p.base)
                clipPath(fabric) {
                    drawRect(Brush.horizontalGradient(listOf(
                        p.ink.copy(if (p.night) .065f else .09f), p.paper.copy(.45f),
                        p.base.copy(.60f), ink.copy(.09f), p.ink.copy(if (p.night) .035f else .12f)),
                        startX = min(x, edge), endX = max(x, edge)))
                    val folds = if (still) 4 else if (sign < 0) 7 else 6
                    val samples = if (still) 20 else 48
                    val shadow = if (p.night) Color.Black else Color(0xff55596a)
                    fun ease(u: Float): Float {
                        val t = u.coerceIn(0f, 1f)
                        return t * t * (3f - 2f * t)
                    }
                    repeat(folds) { fold ->
                        // Individual pleats have different spacings, widths and gathering
                        // depths. The two curtains are cut from the same material but hand
                        // bunched independently. Never line every fold up at one kink.
                        val variation = fold * 2.21f + sign * .83f
                        val ratio = ((fold + .5f) / folds + .026f * sin(variation))
                            .coerceIn(.04f, .96f)
                        val gather = .25f + .13f * sin(variation * .81f + .4f)
                        val fullWidth = (abs(edge - x) / folds * (.74f + .17f * sin(variation + 1f)))
                            .coerceIn(density, 25f * density)

                        // The same profile has zero tangent at its upper/lower join.
                        // The lower fabric follows the widening opening and the narrowing
                        // amount of cloth left beside it; unlike a constant Stroke, a full
                        // ribbon naturally tapers towards the hem without a bright knot.
                        val crests = ArrayList<Offset>(samples + 1)
                        val widths = FloatArray(samples + 1)
                        for (k in 0..samples) {
                            val y = h * k / samples
                            val above = y <= top
                            val u = if (above) y / top.coerceAtLeast(1f)
                                else (y - top) / drop.coerceAtLeast(1f)
                            val blend = ease(u)
                            val hemRatio = if (above) 0f else u*u*(.72f+.28f*u)
                            val compression = if (above) 1f - gather * blend
                                else 1f - gather + gather * .75f * blend
                            val waviness = sin(u * PI.toFloat()).let { it*it }
                            val drift = waviness * (if (above) 1f else -1f) *
                                sin(variation + .5f) * .016f * (edge-x)
                            val crest = x + (edge-x) * (hemRatio + (1f-hemRatio) *
                                ratio * compression) + drift +
                                if (above) 0f else wind * waviness
                            crests += Offset(crest, y)
                            widths[k] = fullWidth * (1f-hemRatio) *
                                (.76f+.24f*compression) * (1f+.13f*waviness*sin(variation))
                        }
                        fun band(from: Float, to: Float, color: Color) {
                            val ribbon = Path().apply {
                                for (k in 0..samples) {
                                    val q = crests[k]
                                    val xx = q.x + sign * widths[k] * from
                                    if (k == 0) moveTo(xx,q.y) else lineTo(xx,q.y)
                                }
                                for (k in samples downTo 0) {
                                    val q = crests[k]
                                    lineTo(q.x + sign * widths[k] * to,q.y)
                                }
                                close()
                            }
                            drawPath(ribbon,color)
                        }
                        // Satin's broad soft reflected light is dark-toned at night; only
                        // a sliver of the crest can catch the aperture's cool light.
                        band(-.55f,.95f, shadow.copy(if (p.night) .10f else .075f))
                        band(.08f,.74f, shadow.copy(if (p.night) .17f else .09f))
                        band(.26f,.55f, shadow.copy(if (p.night) .11f else .065f))
                        band(-.48f,.04f, Color.White.copy(if (p.night) .055f else .16f))
                        band(-.23f,-.05f, Color.White.copy(if (p.night) .052f else .20f))
                    }
                }
                drawPath(hem, p.ink.copy(.22f), style = Stroke(8.dp.toPx()))
                drawPath(hem, ink.copy(.66f), style = Stroke(2.4.dp.toPx()))
                drawPath(hem, Color.White.copy(.76f), style = Stroke(.65.dp.toPx()))
                var y = (if (sign > 0) pitch / 2 else 0f) - slide
                while (y < h) {
                    val at = if (y < top) Offset(x, y) else border(((y - top) / drop).coerceIn(0f, 1f))
                    drawLine(ink.copy(.65f), at, at + Offset(sign * 4.dp.toPx(), -1.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
                    y += pitch
                }
            }
            if (drape.dates > 0f) drawCircle(p.ink.copy(.18f * drape.dates), 12.dp.toPx(), pole)
        }
        val head = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 75.dp
        if (drape.dates > 0f) {
            if (hinge > head + 38.dp) {
                LazyColumn(state = overview, reverseLayout = true, modifier = Modifier.fillMaxWidth().padding(top = head).height(hinge - head - 24.dp)
                    .graphicsLayer { translationX = size.width * (drape.seamX - .5f); alpha = drape.dates }
                    .diaryEdges(45.dp, 26.dp),
                    contentPadding = PaddingValues(top = 45.dp, bottom = 25.dp)) {
                    items(dates.keys.toList(), key = { it }) { day ->
                        val rows = dates.getValue(day)
                        val date = LocalDate.parse(day)
                        Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            for (owner in listOf(DiaryOwner.AIRE, DiaryOwner.YIN)) {
                                val mine = owner == DiaryOwner.YIN
                                val set = rows.filter { it.owner == owner }
                                val ink = if (mine) p.accent else p.gold
                                val alignment = if (mine) Alignment.Start else Alignment.End
                                Column(Modifier.weight(1f).padding(horizontal = 19.dp).clip(RoundedCornerShape(18.dp))
                                    .clickable(remember { MutableInteractionSource() }, GlassPress(still, ink),
                                        onClickLabel = "进入" + owner.signature + "的日记") { open(owner, set.maxWithOrNull(diaryChronology)?.id) }
                                    .padding(horizontal = 5.dp, vertical = 6.dp), horizontalAlignment = alignment) {
                                    if (mine) {
                                        Text(if (day == today) "今天" else "周" + "一二三四五六日"[date.dayOfWeek.value - 1],
                                            style = Infoset.type.title, color = p.ink2)
                                    } else {
                                        Text(day.replace("-", " · "), style = Infoset.type.title, color = p.ink)
                                    }
                                    Row(Modifier.heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (day == today) Text(owner.signature, style = Infoset.type.label, color = ink)
                                        set.take(4).forEach { page ->
                                            Seal(page.visibility == DiaryVisibility.PRIVATE, ink, page.access.pending)
                                        }
                                        if (set.size > 4) Text("+" + (set.size - 4), style = Infoset.type.label, color = ink)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            // The teeth move the date camera. Only the pull tab actually opens the curtain.
            if (hinge > head + 30.dp) Box(Modifier.align(Alignment.TopCenter)
                .graphicsLayer { translationX = widthPx * (drape.seamX - .5f) }
                .offset(y = head).width(36.dp).height(hinge - head - 26.dp)
                .pointerInput(overview) {
                    detectVerticalDragGestures { change, dy ->
                        change.consume()
                        scope.launch { overview.scrollBy(-dy * 2.1f) }
                    }
                })
            Box(Modifier.align(Alignment.TopCenter).offset(y = hinge - 23.dp)
                .graphicsLayer { translationX = widthPx * (drape.seamX - .5f); alpha = drape.dates }
                .testTag("diary.slider").size(46.dp, 57.dp).pointerInput(heightPx) {
                    detectVerticalDragGestures(onDragEnd = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }) { change, dy ->
                        change.consume()
                        apex = (apex + dy / heightPx).coerceIn(.22f, .81f)
                    }
                }.clip(CircleShape).clickable(onClickLabel = "开合天幕") { apex = if (apex > .5f) .3f else .67f },
                contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val metal = Brush.horizontalGradient(listOf(p.gold, Color.White, Color(0xff8a90a1), Color.White, p.gold))
                    drawCircle(metal, 10.dp.toPx(), center - Offset(0f, 6.dp.toPx()))
                    drawRoundRect(metal, center - Offset(8.dp.toPx(), 3.dp.toPx()), Size(16.dp.toPx(), 26.dp.toPx()),
                        androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()), style = Stroke(3.dp.toPx()))
                    drawCircle(p.accent, 4.dp.toPx(), center - Offset(0f, 6.dp.toPx()))
                }
            }
            Box(Modifier.align(Alignment.BottomCenter).graphicsLayer { alpha = drape.dates }.navigationBarsPadding().padding(bottom = 14.dp)
                .size(56.dp).hairlineGlass(CircleShape, p, tint = .76f, elevation = 8.dp).clip(CircleShape)
                .clickable(remember { MutableInteractionSource() }, GlassPress(still, p.accent)) { write() },
                contentAlignment = Alignment.Center) {
                Icon(HugeIcons.Edit03, "写一篇日记", Modifier.size(24.dp), tint = p.accent)
            }
        }
    }
}

@Composable
private fun Seal(privatePage: Boolean, ink: Color, pending: Boolean) {
    Canvas(Modifier.size(19.dp).semantics { contentDescription = if (privatePage) "私密" else "共享" }) {
        val r = size.width * .33f
        drawCircle(ink, r, style = Stroke(.9.dp.toPx()))
        if (privatePage) drawCircle(ink, r * .52f)
        else drawOval(ink, Offset(0f, size.height * .35f), Size(size.width, size.height * .3f), style = Stroke(.9.dp.toPx()))
        if (pending) drawCircle(ink, 1.7.dp.toPx(), Offset(size.width * .9f, 1.8.dp.toPx()))
    }
}

/** A vertical pull may transfer focus to a neighbour on the same date only. */
internal fun diaryLeafStep(dx: Float, dy: Float, slop: Float, previous: Boolean, next: Boolean): Int =
    when {
        !dx.isFinite() || !dy.isFinite() || abs(dy) <= maxOf(slop, abs(dx)) -> 0
        dy < 0f && next -> 1
        dy > 0f && previous -> -1
        else -> 0
    }

// Dates follow the zipper. Creation time (not edit time) orders pages on the same day.
internal val diaryChronology = compareBy<DiaryPageView> { it.day }.thenBy { it.created }.thenBy { it.id }

private class LeafTurn(val from: UUID, val to: UUID, val direction: Int)

@Composable
internal fun HangingDays(
    pages: List<DiaryPageView>, side: DiaryOwner?, list: LazyListState, jumpTo: UUID?, still: Boolean,
    onJump: () -> Unit, latestAtBottom: Boolean = true, reserveUndo: Boolean = false, read: (UUID) -> Unit
) {
    val p = Infoset.palette
    // Like the cover, anchor item zero at the bottom, including short and late-loaded lists.
    // Search keeps its own result order and scroll direction.
    val leaves = remember(pages, latestAtBottom) {
        if (latestAtBottom) pages.sortedWith(diaryChronology.reversed()) else pages
    }
    val above = if (latestAtBottom) 1 else -1
    var turn by remember(list) { mutableStateOf<LeafTurn?>(null) }
    val travel = remember(list) { Animatable(1f) }
    LaunchedEffect(turn, still) {
        if (turn == null || still) travel.snapTo(1f) else {
            travel.snapTo(0f)
            travel.animateTo(1f, tween(460, easing = LinearEasing))
        }
    }
    val target = remember(jumpTo, leaves) { jumpTo?.let { id -> leaves.indexOfFirst { it.id == id } } ?: -1 }
    LaunchedEffect(list, target, jumpTo) {
        if (target >= 0) { turn = null; list.scrollToItem(target); onJump() }
    }
    LazyColumn(Modifier.fillMaxSize().diaryEdges(21.dp, 18.dp),
        state = list, reverseLayout = latestAtBottom && leaves.isNotEmpty(),
        contentPadding = PaddingValues(top = 22.dp, bottom = if (latestAtBottom && !reserveUndo) 18.dp else 78.dp)) {
        if (leaves.isEmpty()) item {
            Text((side?.signature ?: "") + "还没写下第一篇", Modifier.padding(24.dp), style = Infoset.type.bodySmall)
        }
        itemsIndexed(leaves, key = { _, page -> page.id.toString() }) { index, row ->
            val mine = row.owner == DiaryOwner.YIN
            val accent = if (mine) p.accent else p.gold
            val secret = row.visibility == DiaryVisibility.PRIVATE
            val previous = leaves.getOrNull(index + above)?.takeIf { it.day == row.day }?.id
            val next = leaves.getOrNull(index - above)?.takeIf { it.day == row.day }?.id
            val movement = turn
            val focused = movement?.to == row.id
            val leaving = movement?.from == row.id
            // Observe only. The list still owns scrolling and the curtain owns horizontal swipes.
            val pull = if (previous == null && next == null) Modifier else Modifier.pointerInput(row.id, previous, next) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val slop = viewConfiguration.touchSlop
                    while (true) {
                        val point = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        if (point.id != down.id || !point.pressed) break
                        val delta = point.position - down.position
                        if (maxOf(abs(delta.x), abs(delta.y)) <= slop) continue
                        val step = diaryLeafStep(delta.x, delta.y, slop, previous != null, next != null)
                        val destination = when (step) { 1 -> next; -1 -> previous; else -> null }
                        if (destination != null) turn = LeafTurn(row.id, destination, step)
                        break
                    }
                }
            }
            // Group the header with the earliest card so reverseLayout never flips them.
            Column(if (still) Modifier else Modifier.animateItem()) {
                if (previous == null) {
                    Row(Modifier.padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(row.day.replace("-", " · "), style = Infoset.type.title, color = p.ink)
                        HorizontalDivider(Modifier.weight(1f).padding(start = 12.dp), color = accent.copy(.32f))
                    }
                }
                // Each panel hangs from the shared zipper: the right edge of
                // Aire's panel and the left edge of Yin's.
                val tiedRight = !mine
                val shape = RoundedCornerShape(
                    topStart = if (tiedRight) 24.dp else 6.dp, topEnd = if (tiedRight) 6.dp else 24.dp,
                    bottomStart = if (tiedRight) 24.dp else 6.dp, bottomEnd = if (tiedRight) 6.dp else 24.dp
                )
                val source = remember(row.id) { MutableInteractionSource() }
                val held by source.collectIsPressedAsState()
                val tension by animateFloatAsState(if (held) 1f else 0f,
                    if (still) snap() else spring(.72f, 530f), label = "日记横牌牵引")
                Row(Modifier.fillMaxWidth().then(pull).padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (tiedRight) Spacer(Modifier.width(34.dp)) else SideTie(accent, false, tension)
                    Column(Modifier.weight(1f).heightIn(min = 106.dp)
                        .graphicsLayer {
                            translationX = (if (tiedRight) -1f else 1f) * tension * 5.dp.toPx()
                            val hinge = if (tiedRight) -1f else 1f
                            transformOrigin = TransformOrigin(if (tiedRight) 1f else 0f, .5f)
                            val wave = if (!still && movement != null && (focused || leaving)) {
                                val phase = travel.value
                                val t = if (focused) ((phase - .16f) / .84f).coerceAtLeast(0f) else phase
                                -movement.direction * sin(t * 2f * PI.toFloat()) * (1f - t)
                            } else 0f
                            translationY = wave * 2.dp.toPx()
                            rotationZ = hinge * (tension * .65f + wave * .9f)
                        }.hairlineGlass(shape, p, tint = .65f, elevation = 4.dp)
                        .clip(shape).background(Brush.horizontalGradient(
                            if (tiedRight) listOf(p.paper.copy(.70f), accent.copy(.13f)) else listOf(accent.copy(.13f), p.paper.copy(.70f))))
                        .paperGrain(.028f, p.night)
                        .then(if (focused) Modifier.border(1.dp, accent.copy(.42f), shape) else Modifier)
                        .testTag("diary.leaf." + row.id)
                        .semantics { if (previous != null || next != null) selected = focused }
                        .clickable(source, GlassPress(still, accent), role = Role.Button) { read(row.id) }
                        .padding(horizontal = 16.dp, vertical = 15.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Seal(secret, accent, row.access.pending)
                            Text(row.owner.signature + "   " + row.created.clockLabel(), Modifier.weight(1f).padding(start = 6.dp),
                                style = Infoset.type.label, color = p.ink2)
                            if (secret) Text(row.sharingLabel(System.currentTimeMillis(), mine), style = Infoset.type.label, color = accent)
                        }
                        val content = row.content
                        if (content == null) {
                            Canvas(Modifier.fillMaxWidth().height(38.dp)) {
                                drawOval(accent.copy(.52f), center - Offset(31.dp.toPx(), 5.dp.toPx()),
                                    Size(62.dp.toPx(), 10.dp.toPx()), style = Stroke(.8.dp.toPx()))
                                drawCircle(accent, 9.dp.toPx(), center, style = Stroke(1.dp.toPx()))
                                drawCircle(p.paper, 7.dp.toPx())
                            }
                        } else {
                            Text(content.title.ifBlank { content.body }, Modifier.padding(top = 10.dp), maxLines = 2,
                                overflow = TextOverflow.Ellipsis, style = Infoset.type.bodyLong, color = p.ink)
                        }
                    }
                    if (tiedRight) SideTie(accent, true, tension) else Spacer(Modifier.width(34.dp))
                }
            }
        }
    }
}

@Composable
private fun SideTie(ink: Color, right: Boolean, tension: Float) {
    Canvas(Modifier.width(25.dp).height(76.dp)) {
        for (f in listOf(.2f, .8f)) {
            val y = size.height * f
            val shift = tension * 5.dp.toPx()
            val end = if (right) -shift else size.width + shift
            val start = if (right) size.width else 0f
            val at = Offset(end + if (right) 5.dp.toPx() else -5.dp.toPx(), y)
            drawLine(ink.copy(.62f), Offset(start, y), Offset(end, y), 1.dp.toPx())
            drawCircle(ink, 2.dp.toPx(), at)
            drawCircle(ink.copy(.48f), 4.dp.toPx(), at, style = Stroke(.65.dp.toPx()))
        }
    }
}

@Composable
internal fun DiaryEye(pending: Boolean, still: Boolean, busy: Boolean, request: () -> Unit) {
    val p = Infoset.palette
    val phase = curtainBeat(still)
    val feedback = LocalHapticFeedback.current
    val label = if (pending) "撤回申请" else "申请查看"
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Canvas(Modifier.size(150.dp, 124.dp).clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, GlassPress(still, p.gold), enabled = !busy,
                onClickLabel = label) { feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove); request() }
            .semantics { contentDescription = label; role = Role.Button }) {
            val t = phase.value
            val r = size.minDimension * .21f
            val iris = center + Offset(sin(t * .8f) * .08f * r, 0f)
            drawCircle(Brush.radialGradient(listOf(p.gold.copy(.26f), Color.Transparent), center, 2.3f * r), 2.3f * r)
            val outline = Path().apply {
                moveTo(center.x - 2*r, center.y)
                for (sign in listOf(-1, 1)) {
                    cubicTo(center.x + sign*r, center.y + sign*1.55f*r, center.x - sign*r, center.y + sign*1.55f*r,
                        center.x - sign*2*r, center.y)
                }
            }
            drawPath(outline, p.gold, style = Stroke(1.2.dp.toPx()))
            drawCircle(p.gold.copy(.46f), r, iris, style = Stroke(.9.dp.toPx()))
            drawCircle(Brush.radialGradient(listOf(p.ink, p.gold), iris, r), .7f*r, iris)
            drawCircle(p.paper, .55f*r, iris + Offset((if (pending) 0f else .28f)*r, -.11f*r))
            rotate(t*12f, iris) {
                drawCircle(p.gold, .085f*r, iris - Offset(0f, r))
                drawArc(p.accent.copy(.6f), -68f, 134f, false, iris - Offset(1.44f*r, 1.44f*r),
                    Size(2.88f*r, 2.88f*r), style = Stroke(.65.dp.toPx()))
            }
        }
        Text(if (pending) "在等 Aire 回应 · 轻点撤回" else "申请查看", color = p.ink2, style = Infoset.type.label)
    }
}
