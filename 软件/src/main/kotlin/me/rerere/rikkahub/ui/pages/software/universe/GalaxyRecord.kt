package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.assistant.detail.MemoryResult
import me.rerere.rikkahub.ui.pages.assistant.detail.observedVerifiedMemoryFile
import me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH
import me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.TextButton
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.ai.parseLedger
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.assistant.detail.skyReview
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.*

@Stable
internal class GalaxyRecord(
    galaxy: String = "",
    star: String = "",
    playing: Boolean = true,
    lyrics: Boolean = false,
    readingIndex: Int = 0,
    readingOffset: Int = 0,
) {
    val optics = DecisionOptics()
    var readingDecision by mutableStateOf(false)
    var galaxy by mutableStateOf(galaxy)
    var star by mutableStateOf(star)
    var playing by mutableStateOf(playing)
    var lyrics by mutableStateOf(lyrics)
    var drag by mutableStateOf<Float?>(null)
    var position by mutableFloatStateOf(if (lyrics) 1f else 0f)
    var velocity = 0f
    var releaseId by mutableIntStateOf(0)

    fun settle(show: Boolean, speed: Float = 0f) {
        position = drag ?: position
        velocity = speed
        drag = null
        releaseId++
        if (lyrics != show) reveal(show)
    }
    var query by mutableStateOf("")
    var finding by mutableStateOf(false)
    var reading = LazyListState(readingIndex, readingOffset)
    var matches = LazyListState()

    fun reveal(show: Boolean) {
        lyrics = show
        drag = null
        if (!show) {
            query = ""
            finding = false
        }
    }
}

@Composable
internal fun rememberGalaxyRecord(memoryId: String) = rememberSaveable(
    memoryId,
    saver = listSaver<GalaxyRecord, Any>(
        save = {
            listOf(it.galaxy, it.star, it.playing, it.lyrics,
                it.reading.firstVisibleItemIndex, it.reading.firstVisibleItemScrollOffset)
        },
        restore = {
            GalaxyRecord(it[0] as String, it[1] as String, it[2] as Boolean, it[3] as Boolean,
                it.getOrNull(4) as? Int ?: 0, it.getOrNull(5) as? Int ?: 0)
        },
    ),
) { GalaxyRecord() }

// Reserve only a horizontal, single-finger page turn. Leave taps, vertical reading and pinch to the scene.
internal fun Modifier.recordSwipe(record: GalaxyRecord, topPx: Float, bottomPx: Float) = pointerInput(record, topPx, bottomPx) {
    try {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (!record.lyrics && down.position.y in topPx..bottomPx) return@awaitEachGesture
            val start = record.position
            val catching = start > 0f && start < 1f
            if (catching) record.drag = start
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var turning = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.singleOrNull()
                if (change == null || change.id != down.id || change.isConsumed) {
                    if (record.drag != null) record.settle(record.lyrics)
                    break
                }
                tracker.addPosition(change.uptimeMillis, change.position)
                if (!change.pressed) {
                    if (turning) {
                        val speed = (-tracker.calculateVelocity().x / (size.width.coerceAtLeast(1) * .65f))
                            .coerceIn(-3f, 3f)
                        record.settle(RecordTurnPolicy.release(record.drag ?: start, speed), speed)
                    } else if (catching) record.settle(record.lyrics)
                    break
                }
                val travel = change.position - down.position
                if (!turning) {
                    if (travel.getDistance() < viewConfiguration.touchSlop) continue
                    if (!RecordTurnPolicy.claim(if (catching) travel.x > 0f else record.lyrics, travel.x, travel.y)) {
                        if (catching) record.settle(record.lyrics)
                        break
                    }
                    turning = true
                }
                change.consume()
                record.drag = RecordTurnPolicy.progressFrom(start, travel.x, size.width.toFloat())
            }
        }
    } finally {
        if (record.drag != null) record.settle(record.lyrics)
    }
}

internal fun recordLyrics(
    content: String?, members: List<MemoryAtom>,
    evidence: Map<String, Set<Pair<String, String>>> = emptyMap(),
    scoped: Set<String> = emptySet(),
): List<MemoryAtom> {
    if (content == null || !content.contains("\n---\n")) return emptyList()
    val page = parseLedger(content) ?: return emptyList()
    if (page.refs.isEmpty()) return emptyList()
    val live = members.mapNotNull { atom ->
        if (atom.id in scoped) return@mapNotNull null
        atom.ledgerFact(evidence[atom.id].orEmpty())?.ref?.let { it to atom }
    }.toMap()
    return page.refs.mapNotNull(live::get)
}

@Composable
internal fun BoxScope.GalaxyRecordSurface(
    record: GalaxyRecord,
    snapshot: UniverseSnapshot,
    actor: Uuid,
    focused: String?,
    sky: Boolean,
    axisRoot: Boolean,
    searching: Boolean,
    bottom: Dp,
    chrome: @Composable BoxScope.() -> Unit,
    searchButton: FocusRequester,
    onSearch: () -> Unit,
    onGalaxy: (String) -> Unit,
    onOverview: () -> Unit,
    onMode: () -> Unit,
    onStar: (String) -> Unit,
    onInfo: (String) -> Unit,
    onRename: (String) -> Unit,
    onManage: (String) -> Unit,
    onReview: (String) -> Unit,
    footer: (Int) -> Unit,
    detailFooter: (Int) -> Unit,
    opticalShiftY: Float,
    opticalTopPx: Int,
    overviewExtras: @Composable () -> Unit,
    interact: Boolean = true,
    camera: UniverseCamera? = null,
) {
    val palette = Infoset.palette
    val env = Infoset.env
    val rows = snapshot.activeGalaxies
    val current = rows.find { it.id == (focused ?: record.galaxy) } ?: rows.firstOrNull()
    val id = current?.id
    val detail = focused != null && current != null && id == focused
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(id, focused) {
        if (id != null && record.galaxy != id) {
            record.galaxy = id
            record.star = ""
            record.reading = LazyListState()
            record.matches = LazyListState()
            record.reveal(false)
        }
        if (focused == null) record.reveal(false)
    }
    val tracks = remember(snapshot.version, id, snapshot.atoms) {
        val ids = snapshot.membersByGalaxy[id].orEmpty().toHashSet()
        snapshot.atoms.filter { it.memoryId == snapshot.memoryId && it.id in ids && it.state != MemoryAtomState.TOMBSTONED }
    }
    val index = remember(tracks, record.star) { tracks.indexOfFirst { it.id == record.star }.coerceAtLeast(0) }
    val track = tracks.getOrNull(index)
    fun step(delta: Int) {
        if (tracks.isNotEmpty()) record.star = tracks[(index + delta + tracks.size) % tracks.size].id
    }
    LaunchedEffect(detail, sky) {
        if (!detail || !sky) record.readingDecision = false
    }
    if (detail && sky && record.readingDecision) {
        val close = { record.readingDecision = false }
        SoftwareAlertDialog(
            onDismissRequest = close,
            title = { Text("决策档案") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).testTag("memory.decision.archive")) {
                    MemoryResult("总账本", observedVerifiedMemoryFile(snapshot.memoryId, MEMORY_TOTAL_PATH),
                        "record.decision.total", true)
                    MemoryResult("常驻记忆注入", observedVerifiedMemoryFile(snapshot.memoryId, MEMORY_DECISION_PATH),
                        "record.decision.resident", true)
                }
            },
            confirmButton = { TextButton(onClick = close) { Text("合上") } },
        )
    }
    val running = !record.readingDecision && sky && env.active && record.playing && !choosing && interact && tracks.size > 1
    LaunchedEffect(running, track?.id, id, tracks) {
        if (running) {
            delay(6500L)
            step(1)
        }
    }
    val motion = env.atlasMotion
    val spiral by animateFloatAsState(if (sky) 0f else 1f,
        if (motion) tween(420) else snap(), label = "星图与档案")
    if (focused == null && !searching) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val travel = (maxHeight - bottom - 56.dp).coerceAtLeast(0.dp)
            val left = if (axisRoot) 16.dp else 16.dp + 46.dp * spiral
            Box(Modifier.offset(x = left, y = 4.dp + travel * (1f - spiral))
                .testTag(if (sky) "memory.mode.archive" else "memory.mode.sky")
                .atlasAction(if (sky) "总档案" else "总星图", onMode), contentAlignment = Alignment.Center) {
                AtlasSpiral(spiral)
            }
        }
    }
    if (!sky) return
    val signal = if (id != null) skyReview(actor, snapshot.memoryId, id) else null
    val reviewing = signal?.active == true
    val destination = if (detail && record.lyrics) 1f else 0f
    val dragging = record.drag != null
    LaunchedEffect(record, destination, dragging, record.releaseId, motion) {
        if (dragging) return@LaunchedEffect
        if (motion && detail && record.position != destination) {
            val initial = record.velocity
            record.velocity = 0f
            animate(record.position, destination, initialVelocity = initial,
                animationSpec = spring(dampingRatio = 1f, stiffness = 245f, visibilityThreshold = .001f)) { value, speed ->
                if (record.drag == null) {
                    record.position = value.coerceIn(0f, 1f)
                    record.velocity = speed
                }
            }
        }
        record.position = destination
        record.velocity = 0f
    }
    val turn = record.drag ?: if (motion) record.position else destination
    if (!detail) {
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = bottom)
                .onSizeChanged { footer(it.height) },
        ) {
            overviewExtras()
            Box(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 16.dp)) {
                if (id != null) {
                    Box(Modifier.align(Alignment.Center).testTag("memory.record.enter")
                        .atlasAction("进入" + current.name) { onGalaxy(id) }, contentAlignment = Alignment.Center) {
                        RecordWave(reviewing, record.playing && track != null)
                    }
                    RecordButton(RecordIcon.Queue, "切换星系", Modifier.align(Alignment.CenterEnd)) { choosing = true }
                }
            }
        }
    } else {
        BackHandler(record.lyrics && interact && !choosing) {
            if (record.finding) {
                record.finding = false
                record.query = ""
            } else record.reveal(false)
        }
        RecordFaces(record, current, tracks, index, bottom, turn, signal?.title, reviewing,
            onOverview, onInfo, onRename, onStar, onReview, { step(it) }, { choosing = true }, footer,
            detailFooter, opticalShiftY, opticalTopPx, camera)
    }

    Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().heightIn(min = 56.dp)) {
        if (detail && record.finding) {
            SearchCapsule(record.query, {
                record.query = it
                record.matches.requestScrollToItem(0)
            }, "搜索歌词", {
                record.query = ""
                record.finding = false
            }, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), active = true, closeLabel = "关闭")
        } else {
            chrome()
            if (!detail || record.lyrics) {
                RoundSearch(if (detail) "搜索歌词" else "搜索记忆之宇",
                    Modifier.align(Alignment.CenterEnd).padding(end = 60.dp).focusRequester(searchButton)
                        .testTag("memory.universe.search")) {
                    if (detail) record.finding = true else onSearch()
                }
            }
            if (detail) {
                Row(Modifier.align(Alignment.Center).testTag("memory.record.face")
                    .atlasAction(if (record.lyrics) "星系详情" else "星系歌词") { record.reveal(!record.lyrics) },
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    listOf(1f - turn, turn).forEach { weight ->
                        Canvas(Modifier.size(6.dp + 12.dp * weight, 6.dp)) {
                            drawLine(palette.ink.copy(alpha = .52f + weight * .48f),
                                Offset(size.height / 2, center.y), Offset(size.width - size.height / 2, center.y),
                                size.height, StrokeCap.Round)
                        }
                    }
                }
            } else if (track != null) {
                Text(track.statement, color = palette.ink2, style = Infoset.type.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 112.dp))
            }
        }
    }
    if (choosing) {
        GalaxyQueue(rows, id, record.playing && track != null,
            dismiss = { choosing = false },
            select = { choosing = false; onGalaxy(it) },
            manage = { choosing = false; onManage(it) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GalaxyQueue(
    rows: List<UniverseGalaxy>,
    current: String?,
    playing: Boolean,
    dismiss: () -> Unit,
    select: (String) -> Unit,
    manage: (String) -> Unit,
) {
    val p = Infoset.palette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheetState, containerColor = p.base) {
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(.92f).testTag("memory.record.queue"),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 8.dp)) {
            items(rows, key = { it.id }) { row ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .combinedClickable(onLongClickLabel = "管理星系", onLongClick = { manage(row.id) },
                        onClick = { select(row.id) }).padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IText(row.name, Infoset.type.body, Modifier.weight(1f),
                        color = if (current == row.id) p.accent else p.ink)
                    if (current == row.id) RecordWave(false, playing)
                }
                HorizontalDivider(color = p.lineFaint)
            }
        }
    }
}
