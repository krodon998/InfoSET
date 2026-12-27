package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import org.koin.compose.koinInject
import me.rerere.rikkahub.ui.pages.assistant.detail.observedMemoryFile
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.software.visual.*

@Composable
internal fun BoxScope.RecordFaces(
    record: GalaxyRecord,
    galaxy: UniverseGalaxy,
    tracks: List<MemoryAtom>,
    index: Int,
    bottom: Dp,
    turn: Float,
    status: String?,
    working: Boolean,
    overview: () -> Unit,
    info: (String) -> Unit,
    rename: (String) -> Unit,
    star: (String) -> Unit,
    review: (String) -> Unit,
    step: (Int) -> Unit,
    queue: () -> Unit,
    footer: (Int) -> Unit,
    detailFooter: (Int) -> Unit,
    opticalShiftY: Float,
    opticalTopPx: Int,
    camera: UniverseCamera?,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val track = tracks.getOrNull(index)
    val important = remember(tracks) { tracks.count { it.pinned || (it.importance ?: 0.0) >= .8 } }
    val dormant = remember(tracks) { tracks.count { it.state == MemoryAtomState.DORMANT } }
    val motion = Infoset.env.atlasMotion
    // The outgoing face is visual only during a swipe. Never let an invisible
    // play/queue/rename action receive a tap through the incoming lyrics.
    val detailInteractive = !record.lyrics && record.drag == null && turn <= .01f
    val lyricsInteractive = record.lyrics && record.drag == null && turn >= .99f
    val gold = if (p.night) Color(0xFFFFD285) else Color(0xFF886020)
    val compact = Infoset.env.fontScale > 1.30f ||
        androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp < 690
    val headline = if (compact) t.section else t.heading.copy(fontSize = 30.sp, lineHeight = 38.sp)
    val countStyle = if (compact) t.mono else t.mono.copy(fontSize = 14.sp, lineHeight = 22.sp)
    if (turn < 1f) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            // The outside measurement includes the dock/navigation reservation as well as the actual text/controls.
            .onSizeChanged { detailFooter(it.height) }.padding(bottom = bottom)
            .onSizeChanged { footer(it.height) }
            .graphicsLayer {
                alpha = 1f - smooth(turn)
                if (motion) {
                    translationY = turn * 22.dp.toPx()
                    translationX = -turn * 14.dp.toPx()
                }
            }
            .background(Brush.verticalGradient(listOf(Color.Transparent, p.base.copy(.88f), p.base)))
            .padding(horizontal = if (compact) 12.dp else 24.dp, vertical = if (compact) 4.dp else 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).testTag("memory.galaxy.focused.name")
                    .clickable(enabled = detailInteractive, onClickLabel = "重命名星系") { rename(galaxy.id) }.padding(horizontal = 8.dp)) {
                    Text(galaxy.name, style = headline, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp)) {
                        IText("${tracks.size} 颗", countStyle, color = p.ink)
                        IText("·  $important 颗", countStyle, color = gold)
                        IText("·  $dormant 颗", countStyle, color = p.ink2)
                    }
                }
                RecordButton(RecordIcon.Info, "星系信息", Modifier.testTag("memory.galaxy.focused.info"), enabled = detailInteractive) { info(galaxy.id) }
            }
            Text(track?.statement ?: "这个星系还没有记忆", style = if (compact) t.body else t.bodyLong.copy(fontSize = 19.sp), color = p.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable(enabled = track != null && detailInteractive) { track?.let { star(it.id) } }
                    .padding(horizontal = 8.dp, vertical = if (compact) 5.dp else 16.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.End) {
                val fraction = if (track == null) 0f else (index + 1f) / tracks.size
                val progress by animateFloatAsState(fraction, if (motion && index > 0) tween(340) else snap(),
                    label = "记忆位置")
                val phase = wavePhase(working)
                Canvas(Modifier.fillMaxWidth().height(13.dp)) {
                    drawLine(p.ink.copy(.24f), Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
                    val end = size.width * progress
                    val path = Path()
                    for (i in 0..96) {
                        val x = end * i / 96
                        val y = center.y + if (working) sin(x / 4.dp.toPx() - phase.value) * 2.5.dp.toPx() else 0f
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, if (working) gold else p.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    if (track != null) {
                        val point = Offset(end, center.y)
                        val light = if (working) gold else p.accent
                        drawCircle(light, 6.dp.toPx(), point, alpha = .17f)
                        drawCircle(light, 3.5.dp.toPx(), point)
                        drawCircle(p.sheet, 1.65.dp.toPx(), point)
                    }
                }
                IText("${if (track == null) 0 else index + 1}/${tracks.size}", if (compact) t.mono else t.label, color = p.ink2)
            }
            Row(Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else 4.dp).heightIn(min = 60.dp), horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically) {
                RecordButton(RecordIcon.Spiral, "返回全部星系", enabled = detailInteractive, action = overview)
                RecordButton(RecordIcon.Previous, "上一颗", enabled = tracks.size > 1 && detailInteractive) { step(-1) }
                RecordButton(if (record.playing) RecordIcon.Pause else RecordIcon.Play,
                    if (record.playing) "暂停轮播" else "播放记忆", enabled = tracks.size > 1 && detailInteractive) {
                    record.playing = !record.playing
                }
                RecordButton(RecordIcon.Next, "下一颗", enabled = tracks.size > 1 && detailInteractive) { step(1) }
                RecordButton(RecordIcon.Queue, "切换星系", enabled = detailInteractive, action = queue)
            }
        }
    }

    if (turn > 0f || record.lyrics) {
        val path = remember(galaxy.id) { galaxyLedgerPath(galaxy.id) }
        val content = observedMemoryFile(galaxy.memoryId, path)?.content
        val repository = koinInject<AtomicMemoryRepository>()
        // The observer is active only while the lyrics face is present. Source
        // replacement can preserve the edge count and still revoke the old proof.
        val evidence by key(galaxy.memoryId) {
            remember(repository, galaxy.memoryId) {
                repository.observeLedgerEvidence(galaxy.memoryId)
            }.collectAsStateWithLifecycle(initialValue = null)
        }
        val lines by key(galaxy.id, tracks, content, evidence) {
            produceState<List<MemoryAtom>?>(null) {
                // Wait for the scoped source snapshot; never fall back to primary-only.
                val live = evidence ?: return@produceState
                value = withContext(Dispatchers.Default) { recordLyrics(content, tracks, live.sources, live.scoped) }
            }
        }
        val visible = remember(lines, record.query) {
            val q = record.query.trim()
            lines.orEmpty().filter { q.isEmpty() || it.statement.contains(q, true) || it.topic?.contains(q, true) == true }
        }
        val searching = record.query.isNotBlank()
        val reading = if (searching) record.matches else record.reading
        Column(Modifier.fillMaxSize().background(p.base.copy(.84f * smooth(turn)))
            .padding(top = 58.dp, bottom = bottom + 64.dp).padding(horizontal = 20.dp)) {
            // A printed record sleeve: the heading sits on a single engraved rule.
            // The opening wipe follows the same drag coordinate as the needle, not a timer.
            Text(galaxy.name, style = headline, color = p.ink.copy(alpha = turn),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().drawBehind {
                    val span = size.width * (if (motion) smooth(turn) else 1f)
                    if (span > 1f) {
                        val a = Offset(0f, size.height - 1.dp.toPx())
                        val b = Offset(span,a.y)
                        drawLine(Brush.linearGradient(listOf(gold.copy(.65f),p.ink2.copy(.35f),Color.Transparent),
                            a,b),a,b,.8.dp.toPx(),alpha=turn)
                    }
                }.padding(top = 12.dp, bottom = 15.dp))
            // Do not mount an empty lazy list while ledger evidence is being verified:
            // Compose would clamp the saved reading position to row zero.
            if (content == null) {
                IText(if (searching) "没有匹配的歌词" else "等待成曲…", t.body,
                    Modifier.padding(vertical = 14.dp), color = p.ink2.copy(alpha = turn))
            } else if (lines != null) FadingColumn(
                Modifier.fillMaxSize().testTag("memory.record.lyrics")
                    .then(if (Infoset.env.lowGpu || Infoset.env.thermalSevere) Modifier else Modifier.lyricBottomFade(reading)),
                state = reading, contentPadding = PaddingValues(vertical = 14.dp),
            ) {
                if (visible.isEmpty()) item {
                    IText(if (searching) "没有匹配的歌词" else "暂无入选记忆",
                        t.body, color = p.ink2.copy(alpha = turn))
                }
                itemsIndexed(visible, key = { _, atom -> atom.id }) { i, atom ->
                    val heading = atom.topic?.takeIf { it.isNotBlank() && it != visible.getOrNull(i - 1)?.topic }
                    Column(Modifier.fillMaxWidth().graphicsLayer {
                        val lag = (i - reading.firstVisibleItemIndex).coerceIn(0, 6) * .065f
                        val amount = ((turn - lag) / (1f - lag)).coerceIn(0f, 1f)
                        val reveal = smooth(amount)
                        alpha = reveal
                        if (motion) {
                            translationX = 22.dp.toPx() * (1f - reveal)
                            translationY = 12.dp.toPx() * (1f - reveal)
                        }
                    }.clickable(enabled = lyricsInteractive) { star(atom.id) }.padding(vertical = 12.dp)) {
                        if (heading != null) IText(heading, t.section, Modifier.padding(start = 16.dp, bottom = 8.dp),
                            color = gold)
                        // A small cut in the gutter marks the REAL current track; no invented
                        // timestamps, translated lyrics, extra user-facing label or hit target.
                        Text(atom.statement, modifier = Modifier.fillMaxWidth().drawBehind {
                            if (track?.id == atom.id) {
                                val x = 3.dp.toPx()
                                drawLine(gold,Offset(x,5.dp.toPx()),Offset(x,(size.height-5.dp.toPx())
                                    .coerceAtLeast(6.dp.toPx())),1.5.dp.toPx(),StrokeCap.Round)
                            }
                        }.padding(start = if (atom.topic.isNullOrBlank()) 12.dp else 24.dp),
                            style = t.bodyLong.copy(lineHeight = 30.sp),
                            color = if (track?.id == atom.id) p.accent else p.ink)
                    }
                }
            }
        }
        Box(Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = bottom + 6.dp)
            .graphicsLayer { alpha = turn }.testTag("memory.record.review")
            .then(if (lyricsInteractive) Modifier.atlasAction("查看星系整理进度") { review(galaxy.id) } else Modifier.sizeIn(minHeight = 48.dp))
            .padding(start = 12.dp, end = 58.dp)) {
            Text(status ?: if (content == null) "等待成曲…" else "星系整理",
                style = t.label, color = p.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
    }
    if (turn > 0f) RecordArm(Modifier.fillMaxSize().padding(bottom = bottom).graphicsLayer { alpha = smooth(turn) }, turn, p.ink, bottom, opticalShiftY, opticalTopPx,
        record.playing && track != null, index.toFloat() / (tracks.size - 1).coerceAtLeast(1), camera, record.optics)
    if (lyricsInteractive) Box(Modifier.align(Alignment.BottomEnd)
        .padding(end = 14.dp, bottom = bottom + 5.dp).size(56.dp)
        .testTag("memory.record.mini.disc")
        .atlasAction("打开星系处理") { review(galaxy.id) })
}

/** Fade only the trailing glyphs, never the star field or the floating dock. */
private fun Modifier.lyricBottomFade(state: androidx.compose.foundation.lazy.LazyListState): Modifier =
    graphicsLayer {
        compositingStrategy = if (state.canScrollForward) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val height = minOf(size.height, 42.dp.toPx()).coerceAtLeast(1f)
        val brush = Brush.verticalGradient(
            listOf(Color.Transparent, Color.Black), startY = size.height - height, endY = size.height,
        )
        onDrawWithContent {
            drawContent()
            if (state.canScrollForward) {
                drawRect(brush, topLeft = Offset(0f, size.height - height),
                    size = Size(size.width, height), blendMode = BlendMode.DstOut)
            }
        }
    }

private fun armBearing(width: Float, top: Float, height: Float, yaw: Float, pitch: Float) =
    Offset(width * (.815f + .038f * sin(yaw)), top + height * (.173f + .048f * sin(pitch)))

/** Slide the bearing along its arc and fold both segments around it. The near
 * edge casts a longer shadow while the stylus is raised. No independent clocks. */
@Composable
private fun RecordArm(
    modifier: Modifier, turn: Float, color: Color, bottom: Dp,
    opticalShiftY: Float, opticalTopPx: Int, playing: Boolean, progress: Float,
    camera: UniverseCamera?, optics: DecisionOptics,
) {
    val p = Infoset.palette
    val motion = Infoset.env.atlasMotion
    val raised by animateFloatAsState(if (playing) 0f else 1f,
        if (motion) spring(.83f, 340f) else snap(), label = "抬针")
    val groove by animateFloatAsState(progress,
        if (motion) spring(1f, 180f) else snap(), label = "循轨")
    Canvas(modifier) {
        val r = 22.dp.toPx()
        val centerY = ((size.height + bottom.toPx()) * .5f + opticalShiftY).coerceIn(0f, size.height)
        val top = opticalTopPx.toFloat().coerceIn(0f, centerY)
        val h = (centerY - top) * 2f
        if (h <= 0f || size.width <= 0f) return@Canvas
        val spindle = Offset(size.width - 42.dp.toPx(), size.height - 33.dp.toPx())
        val lift = if (motion) 4f * turn * (1f - turn) else 0f
        val armScale = 1f - .53f * turn
        val azimuth = camera?.yaw ?: 0f
        val elevation = camera?.pitch ?: 0f
        val magnification = (camera?.zoom ?: 1f).coerceIn(.6f, 2f)
        val bearing = armBearing(size.width, top, h, azimuth, elevation)
        val pivot = bearing * (1f - turn) + (spindle + Offset(.80f, -.80f) * r) * turn +
            Offset(.54f, -1.6f) * (r * lift)
        val angle = (raised * -.15f + (groove - .5f) * .106f) * (1f - turn) - lift * .24f
        val c = cos(angle)
        val s = sin(angle)
        fun fold(x: Float, y: Float, endX: Float, endY: Float): Offset {
            val shaft = (Offset(size.width * x, top + h * y) - bearing) * (1f - turn) +
                Offset(endX, endY) * (r * turn)
            val yaw = .54f * sin(azimuth) * (1f - turn)
            val pitch = .4f * sin(elevation) * (1f - turn)
            val z = shaft.x * sin(yaw)
            val scale = 1f / (1f - (z * cos(pitch) + shaft.y * sin(pitch)) / size.maxDimension)
            val dx = shaft.x * cos(yaw) * scale
            val dy = (shaft.y * cos(pitch) - z * sin(pitch)) * scale
            return pivot + Offset(c * dx - s * dy, s * dx + c * dy)
        }
        val elbow = fold(.787f, .397f, -.06f, .94f)
        val stylus = fold(.597f, .486f, -.51f, 1.24f)
        val steel = if (p.night) Color(0xFFABC0DF) else Color(0xFF4F6386)
        val shade = Color(0xFF060E21)
        if (turn > .001f) {
            val disc = r * turn
            drawCircle(Brush.sweepGradient(listOf(shade, steel, shade, p.abyss, steel, shade), spindle),
                disc, spindle, alpha = turn)
            drawCircle(p.abyss, disc * .97f, spindle, alpha = .55f * turn)
            for (i in 0..4) drawCircle(Color.White, disc * (.45f + .112f * i), spindle,
                alpha = (.13f + .06f * (i % 2)) * turn, style = Stroke(.48.dp.toPx()))
            drawCircle(p.accent, disc * .35f, spindle, alpha = turn)
            drawCircle(Color.White, disc * .095f, spindle, alpha = turn)
        }
        val shadow = Offset(.7f, 1.6f + 3.8f * lift + 2.4f * raised) * density * armScale
        fun metal(a: Offset, b: Offset, width: Float) {
            val w = width * density * armScale
            val axis = b - a
            val normal = Offset(-axis.y, axis.x) * (w / axis.getDistance().coerceAtLeast(1f))
            drawLine(shade, a + shadow, b + shadow, w * 1.42f, StrokeCap.Round, alpha = .26f)
            drawLine(steel, a, b, w, StrokeCap.Round)
            drawLine(shade, a - normal * .36f, b - normal * .36f, w * .25f, StrokeCap.Round, alpha = .52f)
            drawLine(Color.White, a + normal * .18f, b + normal * .18f, w * .31f, StrokeCap.Round, alpha = .9f)
        }
        optics.project(pivot, elbow, stylus, r * (1.52f + .23f * magnification), azimuth, elevation, density)
        if (turn < 1f) optics.paint(this, false, 1f - turn)
        metal(pivot, elbow, 2.05f)
        metal(elbow, stylus, 2.05f)
        metal(stylus, stylus + (elbow - stylus) * .26f, 5.4f)
        drawCircle(if (playing) p.gold else color, 1.4.dp.toPx() * armScale, stylus)
        val hub = r * (.61f - .39f * turn)
        drawCircle(shade, hub * 1.13f, pivot + shadow, alpha = .28f)
        drawCircle(Brush.sweepGradient(listOf(steel, shade, steel, Color.White, steel, shade, steel), pivot), hub, pivot)
        drawCircle(p.sheet, hub * .89f, pivot, alpha = .86f)
        drawCircle(steel, hub * .56f, pivot, style = Stroke(.86.dp.toPx() * armScale))
        drawCircle(color, hub * .21f, pivot)
        if (turn < 1f) optics.paint(this, true, 1f - turn)
    }
}

internal enum class RecordIcon { Spiral, Previous, Next, Play, Pause, Queue, Info }

@Composable
internal fun RecordButton(
    icon: RecordIcon,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    action: () -> Unit,
) {
    val diameter = if (icon == RecordIcon.Pause || icon == RecordIcon.Play) 58.dp else 48.dp
    val target = if (enabled) modifier.size(diameter).atlasAction(label, action) else modifier.size(diameter)
    Box(target, contentAlignment = Alignment.Center) {
        RecordGlyph(icon, Infoset.palette.ink.copy(alpha = if (enabled) 1f else .32f))
    }
}

@Composable
internal fun RecordGlyph(icon: RecordIcon, ink: Color) {
    val primary = icon == RecordIcon.Play || icon == RecordIcon.Pause
    Canvas(Modifier.size(if (primary) 58.dp else 26.dp)) {
        val r = size.minDimension / 2f
        fun at(x: Float, y: Float) = center + Offset(x, y) * r
        val stroke = 1.85.dp.toPx()
        fun line(x: Float, y: Float, a: Float, b: Float, w: Float = stroke) =
            drawLine(ink, at(x, y), at(a, b), w, StrokeCap.Round)
        if (primary) {
            drawCircle(Brush.linearGradient(listOf(ink.copy(.14f), ink.copy(.024f))), r - stroke)
            drawCircle(Brush.sweepGradient(listOf(ink.copy(.36f), ink.copy(.7f), ink.copy(.2f), ink, ink.copy(.36f))),
                r - stroke, style = Stroke(stroke * .67f))
        }
        if (icon == RecordIcon.Info) drawCircle(ink.copy(.72f), r - stroke, style = Stroke(stroke * .78f))
        when (icon) {
            RecordIcon.Spiral -> {
                val path = Path()
                path.moveTo(center.x, center.y)
                for (i in 1..96) {
                    val t = i / 96f
                    val angle = 10f * t
                    val point = at(t * cos(angle), t * sin(angle))
                    path.lineTo(point.x, point.y)
                }
                drawPath(path, ink, style = Stroke(stroke, cap = StrokeCap.Round))
            }
            RecordIcon.Queue -> {
                for (y in listOf(-.52f, 0f, .52f)) line(-.72f, y, .56f, y)
                line(.34f, .28f, .66f, .52f)
                line(.34f, .76f, .66f, .52f)
            }
            RecordIcon.Pause -> {
                for (x in listOf(-.19f, .19f)) line(x, -.29f, x, .29f, stroke * 1.9f)
            }
            RecordIcon.Info -> {
                drawCircle(ink, stroke * .68f, at(0f, -.4f))
                line(0f, -.04f, 0f, .4f)
            }
            else -> {
                val d = if (icon == RecordIcon.Previous) -1f else 1f
                val w = if (primary) .35f else .56f
                val path = Path()
                path.moveTo(center.x - d * r * w * .76f, center.y - r * w)
                path.lineTo(center.x + d * r * w, center.y)
                path.lineTo(center.x - d * r * w * .76f, center.y + r * w)
                path.close()
                drawPath(path, ink)
                if (!primary) line(.65f * d, -.55f, .65f * d, .55f)
            }
        }
    }
}

@Composable
private fun wavePhase(active: Boolean): State<Float> {
    if (!active || !Infoset.env.atlasMotion) return remember { mutableFloatStateOf(0f) }
    return rememberInfiniteTransition(label = "声波").animateFloat(
        0f, 6.283185f, infiniteRepeatable(tween(1650, easing = LinearEasing)), label = "波峰")
}

@Composable
internal fun RecordWave(working: Boolean, playing: Boolean) {
    val phase = wavePhase(working || playing)
    val p = Infoset.palette
    Canvas(Modifier.size(64.dp, 24.dp)) {
        for (i in -4..4) {
            val x = center.x + i * 6.dp.toPx()
            val y = (if (playing || working) 5f + 3f * cos(i * 1.4f + phase.value) else 1.4f) * 1.dp.toPx()
            val tint = if (working) androidx.compose.ui.graphics.lerp(p.accent, Color(0xFFFFCD82),
                .5f + .5f * sin(i * .5f - phase.value)) else p.ink
            drawLine(tint, Offset(x, center.y - y), Offset(x, center.y + y), 3.dp.toPx(), StrokeCap.Round)
        }
    }
}
