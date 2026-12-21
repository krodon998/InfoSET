package me.rerere.rikkahub.ui.pages.software

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.pager.rememberPagerState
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

@Composable
internal fun DiaryCurtain(
    pages: List<DiaryPageView>, today: String, overview: LazyListState, tilt: Boolean, still: Boolean,
    open: (DiaryOwner?, UUID?) -> Unit, write: () -> Unit
) {
    val p = Infoset.palette
    val dates = remember(pages, today) { (pages.groupBy { it.day } + mapOf(today to pages.filter { it.day == today })).toSortedMap(reverseOrder()) }
    val haptic = LocalHapticFeedback.current
    val shift = skyOffset(tilt)
    val phase = curtainBeat(still)
    val scope = rememberCoroutineScope()
    val stars = remember(still) { Random(2061).run { List(if (still) 200 else 660) { Triple(nextFloat(), nextFloat(), nextFloat()) } } }
    var apex by remember { mutableFloatStateOf(.67f) }
    var pull by remember { mutableFloatStateOf(0f) }
    val side by animateFloatAsState(pull, if (still) snap() else spring(.85f, 580f), label = "侧幕")
    val seam by animateFloatAsState(apex, if (still) snap() else spring(.82f, 550f), label = "拉链")
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().pointerInput(Unit) {
        detectHorizontalDragGestures(onDragStart = { pull = 0f }, onDragCancel = { pull = 0f },
            onDragEnd = {
                if (abs(pull) >= .13f) open(if (pull > 0) DiaryOwner.AIRE else DiaryOwner.YIN, null)
                pull = 0f
            }) { change, amount ->
                change.consume()
                pull = (pull + amount / size.width.coerceAtLeast(1)).coerceIn(-.48f, .48f)
            }
    }.testTag("diary.curtain")) {
        val widthPx = constraints.maxWidth
        val heightPx = constraints.maxHeight.coerceAtLeast(1)
        val hinge = maxHeight * seam
        Canvas(Modifier.fillMaxSize()) {
            val time = phase.value
            val w = size.width
            val h = size.height
            val top = h * seam
            val x = w * (.5f + .72f * side)
            val pole = Offset(x, top)
            drawRect(Brush.verticalGradient(listOf(Color(0xff030618), Color(0xff0b1028), Color(0xff1b3251))))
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
            val pitch = 6.dp.toPx()
            val slide = overview.firstVisibleItemScrollOffset % pitch
            for (sign in listOf(-1, 1)) {
                val ink = if (sign < 0) p.gold else p.accent
                val edge = if (sign < 0) 0f else w
                val wind = if (still) 0f else sin(time * 1.24f + sign) * 5.dp.toPx()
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
                drawPath(fabric, p.base)
                clipPath(fabric) {
                    drawRect(Brush.horizontalGradient(listOf(ink.copy(.14f), p.paper.copy(.42f), ink.copy(.06f),
                        p.base.copy(.4f), ink.copy(.19f), p.ink.copy(.10f)), startX = min(x, edge), endX = max(x, edge)))
                    repeat(5) { fold ->
                        val off = sign * w * (.076f + .087f * fold)
                        val foldPath = Path().apply {
                            moveTo(x + off, 0f)
                            cubicTo(x + off * .77f, top * .48f, x + off + wind, top, edge, h + abs(off))
                        }
                        drawPath(foldPath, Color.White.copy(if (p.night) .024f else .15f), style = Stroke(12.dp.toPx()))
                        drawPath(foldPath, ink.copy(.07f), style = Stroke(.8.dp.toPx()))
                    }
                }
                drawPath(hem, p.ink.copy(.12f), style = Stroke(9.dp.toPx()))
                drawPath(hem, ink.copy(.6f), style = Stroke(2.4.dp.toPx()))
                drawPath(hem, Color.White.copy(.74f), style = Stroke(.78.dp.toPx()))
                var y = (if (sign > 0) pitch / 2 else 0f) - slide
                while (y < h) {
                    val at = if (y < top) Offset(x, y) else border(((y - top) / drop).coerceIn(0f, 1f))
                    drawLine(ink.copy(.65f), at, at + Offset(sign * 4.dp.toPx(), -1.dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
                    y += pitch
                }
            }
            drawCircle(p.ink.copy(.18f), 12.dp.toPx(), pole)
        }
        val head = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding() + 75.dp
        if (hinge > head + 38.dp) {
            LazyColumn(state = overview, reverseLayout = true, modifier = Modifier.fillMaxWidth().padding(top = head).height(hinge - head - 24.dp)
                .graphicsLayer { translationX = size.width * .72f * side; rotationY = side * -14f; cameraDistance = 22f * density }
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = 45.dp.toPx()),
                        blendMode = BlendMode.DstIn)
                },
                contentPadding = PaddingValues(top = 42.dp, bottom = 4.dp)) {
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
                                    onClickLabel = "进入" + owner.signature + "的日记") { open(owner, set.firstOrNull()?.id) }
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
            .offset(y = head).width(36.dp).height(hinge - head - 26.dp)
            .pointerInput(overview) {
                detectVerticalDragGestures { change, dy ->
                    change.consume()
                    scope.launch { overview.scrollBy(-dy * 2.1f) }
                }
            })
        Box(Modifier.align(Alignment.TopCenter).offset(y = hinge - 23.dp)
            .graphicsLayer { translationX = widthPx * .72f * side }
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
        Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 14.dp)
            .size(56.dp).hairlineGlass(CircleShape, p, tint = .76f, elevation = 8.dp).clip(CircleShape)
            .clickable(remember { MutableInteractionSource() }, GlassPress(still, p.accent)) { write() },
            contentAlignment = Alignment.Center) {
            Icon(HugeIcons.Edit03, "写一篇日记", Modifier.size(24.dp), tint = p.accent)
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

@Composable
internal fun HangingDays(
    pages: List<DiaryPageView>, side: DiaryOwner?, list: LazyListState, jumpTo: UUID?, still: Boolean,
    onJump: () -> Unit, close: () -> Unit, read: (UUID) -> Unit
) {
    val p = Infoset.palette
    val days = remember(pages) { pages.groupBy { it.day }.toList().sortedByDescending { it.first } }
    val target = remember(jumpTo, days) { days.indexOfFirst { (_, rows) -> rows.any { it.id == jumpTo } } }
    LaunchedEffect(target, jumpTo) {
        if (target >= 0) list.scrollToItem(target)
    }
    val scope = rememberCoroutineScope()
    val ink = if (side == DiaryOwner.AIRE) p.gold else p.accent
    var backPull by remember { mutableFloatStateOf(0f) }
    val retreat by animateFloatAsState(backPull, if (still) snap() else spring(.86f, 500f), label = "回到拉链")
    LazyColumn(Modifier.fillMaxSize().graphicsLayer {
        translationX = size.width * retreat
        if (!still) {
            rotationY = retreat * -12f
            cameraDistance = 24f * density
            scaleY = 1f - abs(retreat) * .09f
        }
    }
        .pointerInput(side) {
            var dx = 0f
            detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragCancel = { backPull = 0f }, onDragEnd = {
                if ((side == DiaryOwner.AIRE && dx < -58.dp.toPx()) || (side == DiaryOwner.YIN && dx > 58.dp.toPx())) close()
                backPull = 0f
            }) { change, amount ->
                change.consume()
                dx += amount
                val fraction = dx / size.width.coerceAtLeast(1)
                backPull = if (side == DiaryOwner.AIRE) fraction.coerceIn(-.5f, 0f) else fraction.coerceIn(0f, .5f)
            }
        }, state = list, contentPadding = PaddingValues(bottom = 72.dp)) {
        if (days.isEmpty()) item {
            Text((side?.signature ?: "") + "还没写下第一篇", Modifier.padding(24.dp), style = Infoset.type.bodySmall)
        }
        items(days, key = { it.first }) { (day, rows) ->
            val pager = rememberPagerState(initialPage = rows.indexOfFirst { it.id == jumpTo }.coerceAtLeast(0)) { rows.size }
            LaunchedEffect(jumpTo, rows) {
                val index = rows.indexOfFirst { it.id == jumpTo }
                if (index >= 0) { pager.scrollToPage(index); onJump() }
            }
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(day.replace("-", " · "), style = Infoset.type.title, color = p.ink)
                HorizontalDivider(Modifier.weight(1f).padding(horizontal = 10.dp), color = ink.copy(.32f))
                if (rows.size > 1) Text((pager.currentPage + 1).toString() + " / " + rows.size, style = Infoset.type.label, color = ink)
            }
            VerticalPager(state = pager,
                modifier = Modifier.fillMaxWidth().height(if (rows.size > 1) 197.dp else 167.dp).padding(horizontal = 24.dp),
                contentPadding = PaddingValues(vertical = if (rows.size > 1) 16.dp else 2.dp),
                pageSpacing = 2.dp, key = { rows[it].id.toString() }, userScrollEnabled = rows.size > 1) { i ->
                val row = rows[i]
                val mine = row.owner == DiaryOwner.YIN
                val accent = if (mine) p.accent else p.gold
                val secret = row.visibility == DiaryVisibility.PRIVATE
                val shape = RoundedCornerShape(6.dp, 6.dp, 22.dp, 22.dp)
                Box(Modifier.fillMaxWidth().graphicsLayer {
                    if (!still) {
                        val diff = (i - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-1f, 1f)
                        transformOrigin = TransformOrigin(.5f, 0f)
                        cameraDistance = 20f * density
                        rotationX = diff * 29f
                        rotationZ = diff * 1.7f
                        scaleX = 1f - .07f * abs(diff)
                        translationY = -diff * size.height * .05f
                        alpha = 1f - .65f * abs(diff)
                    }
                }.padding(bottom = 14.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(35.dp)) {
                        for (x in listOf(.18f, .82f)) {
                            val at = Offset(size.width * x, size.height)
                            drawLine(accent.copy(.58f), Offset(at.x, 0f), at, .9.dp.toPx())
                            drawCircle(accent, 2.2.dp.toPx(), Offset(at.x, 2.dp.toPx()))
                        }
                    }
                    Column(Modifier.padding(top = 22.dp).fillMaxWidth().heightIn(min = 104.dp).hairlineGlass(shape, p, tint = .63f, elevation = 5.dp)
                        .clip(shape).background(Brush.linearGradient(listOf(accent.copy(if (secret) .17f else .04f), p.paper.copy(.61f))))
                        .paperGrain(.028f, p.night)
                        .clickable(remember { MutableInteractionSource() }, GlassPress(still, accent)) {
                            if (i == pager.currentPage) read(row.id)
                            else scope.launch { if (still) pager.scrollToPage(i) else pager.animateScrollToPage(i) }
                        }.padding(horizontal = 19.dp, vertical = 16.dp)) {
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
                }
            }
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
