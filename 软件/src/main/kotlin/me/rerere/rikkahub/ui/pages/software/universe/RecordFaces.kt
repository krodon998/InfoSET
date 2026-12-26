package me.rerere.rikkahub.ui.pages.software.universe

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
    val gold = Color(0xFFFFD285)
    if (turn < 1f) {
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            // The outside measurement includes the dock/navigation reservation as well as the actual text/controls.
            .onSizeChanged { detailFooter(it.height) }.padding(bottom = bottom)
            .onSizeChanged { footer(it.height) }
            .graphicsLayer { alpha = 1f - turn }
            .background(Brush.verticalGradient(listOf(Color.Transparent, p.base.copy(.88f), p.base)))
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).testTag("memory.galaxy.focused.name")
                    .clickable(enabled = detailInteractive, onClickLabel = "重命名星系") { rename(galaxy.id) }.padding(horizontal = 8.dp)) {
                    Text(galaxy.name, style = t.section, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        IText("${tracks.size} 颗", t.mono, color = p.ink)
                        IText("·  $important 颗", t.mono, color = gold)
                        IText("·  $dormant 颗", t.mono, color = p.ink2)
                    }
                }
                RecordButton(RecordIcon.Info, "星系信息", Modifier.testTag("memory.galaxy.focused.info"), enabled = detailInteractive) { info(galaxy.id) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                // The two principal actions are independent of the playback cursor. Opening the
                // workbench does not start another review, and showing lyrics does not pause it.
                QuietAction(if (working) "整理进度" else "整理", { review(galaxy.id) },
                    Modifier.weight(1f).testTag("memory.record.review.primary"), enabled = detailInteractive)
                QuietAction("看账本", { record.reveal(true) },
                    Modifier.weight(1f).testTag("memory.record.ledger"), enabled = detailInteractive)
            }
            Text(track?.statement ?: "这个星系还没有记忆", style = t.body, color = p.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable(enabled = track != null && detailInteractive) { track?.let { star(it.id) } }
                    .padding(horizontal = 8.dp, vertical = 12.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val fraction = if (track == null) 0f else (index + 1f) / tracks.size
                val progress by animateFloatAsState(fraction, if (motion && index > 0) tween(340) else snap(),
                    label = "记忆位置")
                val phase = wavePhase(working)
                Canvas(Modifier.weight(1f).height(16.dp)) {
                    drawLine(p.ink.copy(.24f), Offset(0f, center.y), Offset(size.width, center.y), 2.dp.toPx())
                    val end = size.width * progress
                    val path = Path()
                    for (i in 0..96) {
                        val x = end * i / 96
                        val y = center.y + if (working) sin(x / 4.dp.toPx() - phase.value) * 2.5.dp.toPx() else 0f
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, if (working) gold else p.accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                    if (track != null) drawCircle(p.ink, 3.dp.toPx(), Offset(end, center.y))
                }
                IText("${if (track == null) 0 else index + 1}/${tracks.size}", t.mono, color = p.ink2)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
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
        Column(Modifier.fillMaxSize().background(p.base.copy(.79f * turn))
            .padding(top = 58.dp, bottom = bottom + 66.dp).padding(horizontal = 24.dp)) {
            Text(galaxy.name, style = t.section, color = p.ink.copy(alpha = turn),
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(vertical = 12.dp))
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
                        alpha = amount
                        translationY = if (motion) 20.dp.toPx() * (1f - amount) else 0f
                    }.clickable(enabled = lyricsInteractive) { star(atom.id) }.padding(vertical = 12.dp)) {
                        if (heading != null) IText(heading, t.label, Modifier.padding(bottom = 5.dp), color = gold)
                        Text(atom.statement, style = t.title.copy(lineHeight = 30.sp),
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
    RecordArm(Modifier.fillMaxSize().padding(bottom = bottom), turn, p.ink, bottom, opticalShiftY, opticalTopPx)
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

@Composable
private fun RecordArm(
    modifier: Modifier, turn: Float, color: Color, bottom: Dp,
    opticalShiftY: Float, opticalTopPx: Int,
) {
    Canvas(modifier) {
        val small = 22.dp.toPx()
        // Align the opening arm with the actual disc aperture, not the full-screen midpoint.
        // The smaller spindle retains its existing bottom-right destination throughout the page turn.
        val opticalCenter = ((size.height + bottom.toPx()) * .5f + opticalShiftY).coerceIn(0f, size.height)
        val opticalTop = opticalTopPx.toFloat().coerceIn(0f, opticalCenter)
        val apertureHeight = (opticalCenter - opticalTop) * 2f
        val pivot = Offset(size.width * .87f, opticalTop + apertureHeight * .16f)
        val joint = Offset(size.width * .78f, opticalTop + apertureHeight * .43f)
        val tip = Offset(size.width * .60f, opticalCenter)
        val spindle = Offset(size.width - 42.dp.toPx(), size.height - 31.dp.toPx())
        val stroke = 2.dp.toPx()
        fun travel(from: Offset, x: Float, y: Float) =
            from * (1f - turn) + (spindle + Offset(x, y) * small) * turn -
                Offset(0f, sin(turn * 3.141593f) * small)
        if (turn > 0f) {
            drawCircle(color.copy(.7f * turn), small * turn, spindle, style = Stroke(stroke))
            drawCircle(color.copy(.4f * turn), small * .68f * turn, spindle, style = Stroke(stroke / 2f))
            drawCircle(color.copy(turn), small * .16f * turn, spindle)
        }
        val a = travel(pivot, .9f, -.84f)
        val b = travel(joint, .84f, .24f)
        val c = travel(tip, .43f, .52f)
        drawLine(color.copy(.72f), a, b, stroke, StrokeCap.Round)
        drawLine(color.copy(.72f), b, c, stroke, StrokeCap.Round)
        drawLine(color, c, c + (b - c) * .22f, stroke * 2.8f, StrokeCap.Round)
        drawCircle(color.copy(.18f), small * (.77f - .52f * turn), a)
        drawCircle(color, small * (.32f - .18f * turn), a, style = Stroke(stroke))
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
    val target = if (enabled) modifier.atlasAction(label, action) else modifier.size(48.dp)
    Box(target, contentAlignment = Alignment.Center) {
        RecordGlyph(icon, Infoset.palette.ink.copy(alpha = if (enabled) 1f else .32f))
    }
}

@Composable
internal fun RecordGlyph(icon: RecordIcon, ink: Color) {
    val primary = icon == RecordIcon.Play || icon == RecordIcon.Pause
    Canvas(Modifier.size(if (primary) 48.dp else 24.dp)) {
        val r = size.minDimension / 2f
        fun at(x: Float, y: Float) = center + Offset(x, y) * r
        val stroke = 1.85.dp.toPx()
        fun line(x: Float, y: Float, a: Float, b: Float, w: Float = stroke) =
            drawLine(ink, at(x, y), at(a, b), w, StrokeCap.Round)
        if (primary || icon == RecordIcon.Info) drawCircle(ink.copy(.72f), r - stroke, style = Stroke(stroke * .78f))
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
