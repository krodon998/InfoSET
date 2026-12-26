package me.rerere.rikkahub.ui.pages.software

import android.app.DatePickerDialog
import android.graphics.Paint
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.primaryMemoryGalaxies
import me.rerere.rikkahub.ui.pages.software.universe.starDepthOpacity
import me.rerere.rikkahub.ui.pages.software.visual.FadingColumn
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import me.rerere.rikkahub.ui.pages.software.visual.fadingScroll
import org.koin.compose.koinInject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

private data class ProjectedMemoryStar(
    val atom: MemoryAtom,
    val center: Offset,
    val radius: Float,
    val depth: Float,
    val galaxyId: String? = null,
    val colorKey: String? = null,
)

private data class GalaxyWorldPoint(
    val x: Float,
    val y: Float,
    val z: Float,
)

private data class ProjectedGalaxy(
    val id: String,
    val center: Offset,
    val hitRadius: Float,
)

internal enum class MemoryDisplayMode {
    ARCHIVE,
    SKY,
}

@Composable
internal fun MemoryStarMap(
    memoryId: String,
    atoms: List<MemoryAtom>,
    modifier: Modifier = Modifier,
    onOpenMarkdownSource: (memoryId: String, path: String) -> Unit = { _, _ -> },
    onOpenChatSource: (conversationId: String, messageId: String?) -> Unit = { _, _ -> },
    onUpdateAtom: (MemoryAtom) -> Unit = {},
    onDeleteAtom: (MemoryAtom) -> Unit = {},
    overviewChrome: @Composable BoxScope.() -> Unit = {},
) {
    SoftwareVisualHost {
        ObservationSurface {
            val p = Infoset.palette
            val t = Infoset.type
            val graphSettings by koinInject<me.rerere.rikkahub.data.datastore.SettingsStore>().settingsFlow.collectAsStateWithLifecycle()
            val context = LocalContext.current
            val renderHealth = remember(context) { SkyRenderHealth(context) }
            val fallbackOnEntry = remember(memoryId, graphSettings.memoryUniverseSafeView) {
                shouldStartMemoryArchive(
                    safeViewEnabled = graphSettings.memoryUniverseSafeView,
                    consecutiveUnfinished = renderHealth.consecutiveUnfinishedCount(),
                )
            }
            val edgeStyles = graphSettings.graphEdgeStyles[memoryId].orEmpty()
            val galaxyRepository = koinInject<MemoryGalaxyRepository>()
            val galaxyService = koinInject<MemoryGalaxyService>()
            val eventRunner = koinInject<EventRunner>()
            val libraryGalaxies by remember(galaxyRepository, memoryId) {
                galaxyRepository.observe(memoryId)
            }.collectAsStateWithLifecycle(initialValue = emptyList())
            LaunchedEffect(galaxyService, eventRunner, memoryId) {
                galaxyService.ensureUniverseBootstrap(memoryId)
                withContext(Dispatchers.Default) {
                    runCatching { eventRunner.run(memoryId) }
                        .onFailure { failure ->
                            Log.w("MemoryUniverse", "event projection on entry failed for $memoryId", failure)
                        }
                }
            }
            val primaryGalaxies = remember(libraryGalaxies) { libraryGalaxies.filter { it.status == "ACTIVE" } }
            var focusedId by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            val focused = primaryGalaxies.firstOrNull { it.id == focusedId }
            val multiGalaxyOverview = focused == null
            val groups = remember(atoms, primaryGalaxies, focused) {
                me.rerere.rikkahub.data.repository.projectMemoryStars(atoms, primaryGalaxies, focused?.id)
            }
            val galaxies = groups.galaxies
            val primaryGalaxyByAtom = remember(primaryGalaxies) {
                memoryPrimaryGalaxyByAtom(primaryGalaxies)
            }
            var yaw by rememberSaveable { mutableFloatStateOf(-0.34f) }
            var pitch by rememberSaveable { mutableFloatStateOf(.56f) }
            var zoom by rememberSaveable { mutableFloatStateOf(1f) }
            var displayMode by rememberSaveable(memoryId) {
                mutableStateOf(if (fallbackOnEntry) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY)
            }
            var showSafeNotice by rememberSaveable(memoryId) { mutableStateOf(fallbackOnEntry) }
            var renderAttempt by remember(memoryId) { mutableIntStateOf(0) }
            var renderedAttempt by remember(memoryId) { mutableIntStateOf(-1) }
            var widthPx by remember { mutableIntStateOf(0) }
            var heightPx by remember { mutableIntStateOf(0) }
            var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
            var selectedGalaxy by rememberSaveable { mutableStateOf<String?>(null) }
            var editingId by remember { mutableStateOf<String?>(null) }
            var editTopic by remember { mutableStateOf("") }
            var editStatement by remember { mutableStateOf("") }
            var editDate by remember { mutableStateOf<LocalDate?>(null) }
            val zone = remember { ZoneId.systemDefault() }

            LaunchedEffect(memoryId, graphSettings.memoryUniverseSafeView) {
                if (shouldStartMemoryArchive(
                        safeViewEnabled = graphSettings.memoryUniverseSafeView,
                        consecutiveUnfinished = renderHealth.consecutiveUnfinishedCount(),
                    )
                ) {
                    displayMode = MemoryDisplayMode.ARCHIVE
                    showSafeNotice = true
                }
            }
            LaunchedEffect(memoryId, displayMode) {
                if (displayMode == MemoryDisplayMode.SKY) {
                    renderHealth.markPending()
                    renderAttempt += 1
                }
            }
            LaunchedEffect(memoryId, displayMode, renderAttempt, widthPx, heightPx) {
                val attempt = renderAttempt
                if (
                    displayMode == MemoryDisplayMode.SKY &&
                    attempt > 0 &&
                    renderedAttempt != attempt &&
                    widthPx > 0 &&
                    heightPx > 0
                ) {
                    // The first callback starts a frame containing the sized Canvas; the second runs
                    // only after that frame has had a chance to draw.
                    withFrameNanos { }
                    withFrameNanos { }
                    if (displayMode == MemoryDisplayMode.SKY && renderAttempt == attempt) {
                        renderHealth.markRendered()
                        renderedAttempt = attempt
                    }
                }
            }

            val projected = remember(
                groups,
                widthPx,
                heightPx,
                yaw,
                pitch,
                zoom,
                multiGalaxyOverview,
                primaryGalaxyByAtom
            ) {
                if (widthPx <= 0 || heightPx <= 0) {
                    emptyList()
                } else {
                    val freeAtoms = groups.unassigned
                    buildList {
                        galaxies.forEachIndexed { galaxyIndex, galaxy ->
                            val allMembers = groups.members.getValue(galaxy.id)
                            val members = if (multiGalaxyOverview) {
                                allMembers.filter { primaryGalaxyByAtom[it.id] == galaxy.id }
                            } else {
                                allMembers
                            }
                            if (members.isEmpty()) return@forEachIndexed

                            val firstTime = memoryVisualTime(members.first())
                            val lastTime = memoryVisualTime(members.last())
                            val origin = galaxyWorldCenter(galaxy.id, galaxyIndex, galaxies.size)
                            val localScale = galaxyLocalScale(galaxies.size)
                            members.forEachIndexed { index, atom ->
                                add(
                                    projectMemoryAtom(
                                        atom = atom,
                                        index = index,
                                        count = members.size,
                                        firstTime = firstTime,
                                        lastTime = lastTime,
                                        coreId = members.first().id,
                                        origin = origin,
                                        localScale = localScale,
                                        galaxyId = galaxy.id,
                                        colorKey = galaxy.colorKey,
                                        width = widthPx.toFloat(),
                                        height = heightPx.toFloat(),
                                        yaw = yaw,
                                        pitch = pitch,
                                        zoom = zoom,
                                    )
                                )
                            }
                        }

                        freeAtoms.forEachIndexed { index, atom ->
                            add(
                                projectUnassignedAtom(
                                    atom = atom,
                                    index = index,
                                    count = freeAtoms.size,
                                    width = widthPx.toFloat(),
                                    height = heightPx.toFloat(),
                                    yaw = yaw,
                                    pitch = pitch,
                                    zoom = zoom,
                                )
                            )
                        }
                    }.sortedBy { it.depth }
                }
            }

            val projectedGalaxies = remember(galaxies, widthPx, heightPx, yaw, pitch, zoom, multiGalaxyOverview) {
                if (!multiGalaxyOverview || widthPx <= 0 || heightPx <= 0) {
                    emptyList()
                } else {
                    galaxies.mapIndexed { index, galaxy ->
                        val origin = galaxyWorldCenter(galaxy.id, index, galaxies.size)
                        val (center, depthScale) = projectGalaxyPoint(
                            origin.x,
                            origin.y,
                            origin.z,
                            widthPx.toFloat(),
                            heightPx.toFloat(),
                            yaw,
                            pitch,
                            zoom,
                        )
                        ProjectedGalaxy(
                            id = galaxy.id,
                            center = center,
                            hitRadius = (
                                min(widthPx, heightPx) * .43f * zoom * depthScale *
                                    galaxyLocalScale(galaxies.size) * .72f
                                ).coerceAtLeast(34f),
                        )
                    }
                }
            }
            val selected = remember(atoms, selectedId) { atoms.firstOrNull { it.id == selectedId } }
            var focusEntryOrigin by remember { mutableStateOf<Offset?>(null) }
            fun changeGalaxy(id: String?, origin: Offset? = null) {
                selectedId = null
                selectedGalaxy = null
                focusEntryOrigin = if (id == null) null else origin
                focusedId = id
                zoom = if (id == null) 1f else 1.12f
            }
            BackHandler(enabled = selected != null || focused != null) {
                if (selected != null) selectedId = null else changeGalaxy(null)
            }
            val focusStar = projected.firstOrNull { it.atom.id == selectedId && it.galaxyId == selectedGalaxy }
            val center = Offset(widthPx / 2f, heightPx / 2f)
            val focusScale = if (focusStar == null) 1f else 1.18f
            val focusDuration = if (Infoset.env.reducedMotion) 0 else 200
            val scale by animateFloatAsState(focusScale, tween(focusDuration), label = "memory focus scale")
            val pan by animateOffsetAsState(
                focusStar?.let { (center - it.center) * focusScale } ?: Offset.Zero,
                tween(focusDuration),
                label = "memory focus position",
            )
            val galaxyFocusProgress by animateFloatAsState(
                targetValue = if (focused == null) 0f else 1f,
                animationSpec = tween(if (Infoset.env.reducedMotion) 0 else 360),
                label = "memory galaxy focus",
            )
            val galaxyEntryScale = if (focused == null) 1f else .44f + .56f * galaxyFocusProgress
            val galaxyEntryPan = if (focused == null) {
                Offset.Zero
            } else {
                focusEntryOrigin?.let { (it - center) * (1f - galaxyFocusProgress) } ?: Offset.Zero
            }
            val editing = remember(atoms, editingId) { atoms.firstOrNull { it.id == editingId } }

            editing?.let { atom ->
                SoftwareAlertDialog(
                    onDismissRequest = { editingId = null },
                    containerColor = p.paper,
                    title = { IText("编辑记忆星", t.title) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = editTopic,
                                onValueChange = { editTopic = it },
                                label = { IText("标题 / 主题", t.bodySmall) },
                                singleLine = true,
                            )
                            OutlinedTextField(
                                value = editStatement,
                                onValueChange = { editStatement = it },
                                label = { IText("正文", t.bodySmall) },
                                minLines = 3,
                                maxLines = 7,
                            )
                            QuietAction(
                                editDate?.let { "发生日期 · $it" } ?: "发生日期 · 未知",
                                {
                                    val seed = editDate ?: LocalDate.now(zone)
                                    DatePickerDialog(
                                        context,
                                        { _, year, month, day ->
                                            editDate = LocalDate.of(year, month + 1, day)
                                        },
                                        seed.year,
                                        seed.monthValue - 1,
                                        seed.dayOfMonth,
                                    ).show()
                                },
                            )
                            if (editDate != null) {
                                QuietAction("清除日期", { editDate = null })
                            }
                        }
                    },
                    confirmButton = {
                        QuietAction(
                            "保存",
                            {
                                val statement = editStatement.trim()
                                if (statement.isNotEmpty()) {
                                    onUpdateAtom(
                                        atom.copy(
                                            statement = statement,
                                            topic = editTopic.trim().takeIf { it.isNotEmpty() },
                                            occurredAt = editDate
                                                ?.atStartOfDay(zone)
                                                ?.toInstant()
                                                ?.toEpochMilli(),
                                        )
                                    )
                                    editingId = null
                                }
                            },
                            enabled = editStatement.isNotBlank(),
                        )
                    },
                    dismissButton = {
                        QuietAction("取消", { editingId = null })
                    },
                )
            }

            BoxWithConstraints(modifier.background(p.base)) {
                val skyAlpha by animateFloatAsState(
                    targetValue = if (displayMode == MemoryDisplayMode.SKY || selected != null) 1f else 0f,
                    animationSpec = tween(if (Infoset.env.reducedMotion) 0 else 320),
                    label = "memory archive sky transition",
                )
                // 档案模式时把星图层真正收起，不让一层透明的全屏 Canvas 留在 LazyColumn 上面抢手势。
                // 从档案点进原子后再恢复星图层，因为 AtomDetails 也挂在这一层里。
                Column(
                    Modifier
                        .graphicsLayer { alpha = skyAlpha }
                        .then(
                            if (displayMode == MemoryDisplayMode.ARCHIVE && selected == null) {
                                Modifier.height(0.dp)
                            } else {
                                Modifier
                            }
                        )
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f).testTag("memory.galaxy.canvas")
                            .clipToBounds()
                            .onSizeChanged {
                                widthPx = it.width
                                heightPx = it.height
                            }
                            .semantics {
                                contentDescription = if (focused == null) {
                                    "记忆之宇多星系总览，共${galaxies.size}个星系、${atoms.size}颗原子星。右拖看左面，左拖看右面；下拖看顶面，上拖看底面；双指缩放；点星系进入单星系观察。"
                                } else {
                                    "记忆之宇单星系观察：${focused.name}，共${projected.size}颗原子星。右拖看左面，左拖看右面；下拖看顶面，上拖看底面；双指缩放；点星查看原文。"
                                }
                            }
                            .then(
                                if (displayMode == MemoryDisplayMode.SKY) {
                                    Modifier
                                        .pointerInput(atoms, focused?.id) {
                                            detectTransformGestures { _, pan, gestureZoom, rotation ->
                                                val orbitX = memoryGalaxyDragComponent(pan.x, focused != null)
                                                val orbitY = memoryGalaxyDragComponent(pan.y, focused != null)
                                                yaw = memoryYawAfterHorizontalDrag(yaw, orbitX) +
                                                    rotation * (PI.toFloat() / 180f) * .35f
                                                pitch = memoryPitchAfterVerticalDrag(pitch, orbitY)
                                                zoom = (zoom * gestureZoom).coerceIn(.58f, 2.4f)
                                            }
                                        }
                                        .pointerInput(
                                            projected,
                                            projectedGalaxies,
                                            focused?.id,
                                            galaxyEntryScale,
                                            galaxyEntryPan
                                        ) {
                                            detectTapGestures { point ->
                                                val combinedScale = scale * galaxyEntryScale
                                                val combinedPan = pan + galaxyEntryPan
                                                val chartPoint = center + (point - center - combinedPan) / combinedScale
                                                if (focused == null) {
                                                    val galaxyHit = projectedGalaxies
                                                        .filter {
                                                            (it.center - chartPoint).getDistance() <= it.hitRadius
                                                        }
                                                        .minByOrNull { (it.center - chartPoint).getDistance() }
                                                    if (galaxyHit != null) {
                                                        changeGalaxy(galaxyHit.id, galaxyHit.center)
                                                        return@detectTapGestures
                                                    }
                                                }
                                                val hit = projected
                                                    .asReversed()
                                                    .filter { star ->
                                                        (star.center - chartPoint).getDistance() <=
                                                            maxOf(18f, star.radius * 2.2f)
                                                    }
                                                    .minByOrNull { star -> (star.center - chartPoint).getDistance() }
                                                if (memoryStarMapShouldOpenGalaxy(focused?.id, hit?.galaxyId)) {
                                                    changeGalaxy(hit?.galaxyId, hit?.center)
                                                } else {
                                                    selectedGalaxy = hit?.galaxyId
                                                    selectedId = hit?.atom?.id
                                                }
                                            }
                                        }
                                } else {
                                    Modifier
                                },
                            )
                    ) {
                        Canvas(Modifier.matchParentSize().graphicsLayer {
                            scaleX = scale * galaxyEntryScale
                            scaleY = scale * galaxyEntryScale
                            translationX = pan.x + galaxyEntryPan.x
                            translationY = pan.y + galaxyEntryPan.y
                        }) {
                            if (size.minDimension <= 0f) return@Canvas
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val fieldRadius = min(size.width, size.height) * .46f
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(
                                        p.accent.copy(alpha = if (multiGalaxyOverview) .095f else .12f),
                                        p.steel.copy(alpha = .025f),
                                        p.accent.copy(alpha = 0f),
                                    ),
                                    center = center,
                                    radius = fieldRadius,
                                ),
                                radius = fieldRadius,
                                center = center,
                            )
                            if (multiGalaxyOverview) {
                                listOf(.34f, .60f, .86f).forEachIndexed { index, fraction ->
                                    drawCircle(
                                        color = p.lineFaint.copy(alpha = .42f - index * .08f),
                                        radius = fieldRadius * fraction,
                                        center = center,
                                        style = Stroke(.58.dp.toPx()),
                                    )
                                }
                                drawLine(
                                    p.lineFaint.copy(alpha = .38f),
                                    Offset(center.x, 0f),
                                    Offset(center.x, size.height),
                                    .55.dp.toPx()
                                )
                                drawLine(
                                    p.lineFaint.copy(alpha = .28f),
                                    Offset(0f, center.y),
                                    Offset(size.width, center.y),
                                    .55.dp.toPx()
                                )
                            }
                            // Diffuse spiral arms describe the coordinate field. Only real atoms
                            // receive point sprites and hit targets.
                            fun drawArms(
                                galaxyKey: String,
                                origin: GalaxyWorldPoint,
                                extent: Float,
                                tint: Color,
                                memberCount: Int,
                            ) {
                                val depthLight = starDepthOpacity(rotatedDepth(origin.x, origin.y, origin.z, yaw, pitch))
                                val nucleus = projectGalaxyPoint(
                                    origin.x,
                                    origin.y,
                                    origin.z,
                                    size.width,
                                    size.height,
                                    yaw,
                                    pitch,
                                    zoom,
                                ).first
                                val glow = (size.minDimension * extent * zoom *
                                    if (multiGalaxyOverview) .38f else .50f).coerceAtLeast(1f)
                                drawCircle(
                                    Brush.radialGradient(
                                        listOf(
                                            tint.copy(alpha = (if (multiGalaxyOverview) .20f else .30f) * depthLight),
                                            tint.copy(alpha = .055f * depthLight),
                                            tint.copy(alpha = 0f),
                                        ),
                                        nucleus,
                                        glow,
                                    ),
                                    glow,
                                    nucleus,
                                )

                                if (!multiGalaxyOverview) {
                                    val timeRail = Path()
                                    for (step in 0..96) {
                                        val angle = step / 96f * PI.toFloat() * 2f
                                        val local = galaxyLocalToWorld(
                                            galaxyKey,
                                            origin,
                                            cos(angle) * extent * .96f,
                                            0f,
                                            sin(angle) * extent * .96f,
                                        )
                                        val point = projectGalaxyPoint(
                                            local.x,
                                            local.y,
                                            local.z,
                                            size.width,
                                            size.height,
                                            yaw,
                                            pitch,
                                            zoom,
                                        ).first
                                        if (step ==
                                            0) {
                                            timeRail.moveTo(point.x, point.y)
                                        } else {
                                            timeRail.lineTo(point.x, point.y)
                                        }
                                    }
                                    drawPath(
                                        timeRail,
                                        p.gold.copy(alpha = .22f),
                                        style = Stroke(.72.dp.toPx()),
                                    )
                                }

                                repeat(2) { arm ->
                                    val path = Path()
                                    for (step in 0..96) {
                                        val t = step / 96f
                                        val angle = t * ARM_TURN + arm * PI.toFloat()
                                        val r = spiralRadius(t) * extent
                                        val world = galaxyLocalToWorld(
                                            galaxyKey,
                                            origin,
                                            cos(angle) * r,
                                            0f,
                                            sin(angle) * r,
                                        )
                                        val point = projectGalaxyPoint(
                                            world.x,
                                            world.y,
                                            world.z,
                                            size.width,
                                            size.height,
                                            yaw,
                                            pitch,
                                            zoom,
                                        ).first
                                        if (step == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                                    }
                                    drawPath(
                                        path,
                                        tint.copy(alpha = (if (multiGalaxyOverview) .040f else .075f) * depthLight),
                                        style = Stroke(glow * if (multiGalaxyOverview) .065f else .10f),
                                    )
                                    drawPath(
                                        path,
                                        tint.copy(alpha = (if (multiGalaxyOverview) .15f else .25f) * depthLight),
                                        style = Stroke(if (multiGalaxyOverview) .66.dp.toPx() else .88.dp.toPx()),
                                    )
                                }

                                val dustCount = if (multiGalaxyOverview) {
                                    34
                                } else {
                                    (128 + memberCount * 3).coerceAtMost(220)
                                }
                                repeat(dustCount) { dustIndex ->
                                    val t = (dustIndex + .5f) / dustCount
                                    val branch = (dustIndex and 1) * PI.toFloat()
                                    val jitter = hashSigned("$galaxyKey:$dustIndex", 0x42A7D31) * .28f
                                    val radialJitter = 1f + hashSigned("$galaxyKey:$dustIndex", 0x19C6A13) * .18f
                                    val angle = t * ARM_TURN + branch + jitter
                                    val r = spiralRadius(t) * extent * radialJitter
                                    val yJitter = hashSigned("$galaxyKey:$dustIndex", 0x5B82E49) *
                                        extent * if (multiGalaxyOverview) .075f else .045f
                                    val world = galaxyLocalToWorld(
                                        galaxyKey,
                                        origin,
                                        cos(angle) * r,
                                        yJitter,
                                        sin(angle) * r,
                                    )
                                    val point = projectGalaxyPoint(
                                        world.x,
                                        world.y,
                                        world.z,
                                        size.width,
                                        size.height,
                                        yaw,
                                        pitch,
                                        zoom,
                                    ).first
                                    val dustRadius = (
                                        if (dustIndex % 11 == 0) {
                                            1.12f
                                        } else if (dustIndex % 5 == 0) {
                                            .76f
                                        } else {
                                            .48f
                                        }
                                        ).dp.toPx()
                                    val dustLight = starDepthOpacity(rotatedDepth(world.x, world.y, world.z, yaw, pitch))
                                    drawCircle(
                                        tint.copy(alpha = (if (multiGalaxyOverview) .22f else .38f) * dustLight * dustLight),
                                        dustRadius,
                                        point,
                                    )
                                }

                                val core = (glow * if (multiGalaxyOverview) .085f else .060f)
                                    .coerceAtLeast(2.dp.toPx())
                                drawCircle(
                                    Brush.radialGradient(
                                        listOf(
                                            Color.White.copy(alpha = .94f * depthLight),
                                            tint.copy(alpha = .84f * depthLight),
                                            tint.copy(alpha = 0f),
                                        ),
                                        center = nucleus - Offset(core * .28f, core * .30f),
                                        radius = core * 1.8f,
                                    ),
                                    core,
                                    nucleus,
                                )
                                drawCircle(
                                    tint.copy(alpha = (if (multiGalaxyOverview) .58f else .76f) * depthLight),
                                    core * 1.45f,
                                    nucleus,
                                    style = Stroke(.7.dp.toPx()),
                                )
                            }
                            galaxies.forEachIndexed { index, galaxy ->
                                drawArms(
                                    galaxyKey = galaxy.id,
                                    origin = galaxyWorldCenter(galaxy.id, index, galaxies.size),
                                    extent = galaxyLocalScale(galaxies.size),
                                    tint = galaxyColor(galaxy.colorKey, galaxy.id),
                                    memberCount = groups.members[galaxy.id].orEmpty().size,
                                )
                            }

                            if (multiGalaxyOverview) {
                                val native = drawContext.canvas.nativeCanvas
                                val namePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    color = p.ink.toArgb()
                                    textSize = 10.dp.toPx()
                                    typeface = android.graphics.Typeface.create(
                                        android.graphics.Typeface.DEFAULT,
                                        android.graphics.Typeface.BOLD,
                                    )
                                }
                                val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                                    color = p.ink2.toArgb()
                                    textSize = 8.dp.toPx()
                                    typeface = android.graphics.Typeface.MONOSPACE
                                }
                                val labelYById = mutableMapOf<String, Float>()
                                val placed = mutableListOf<Offset>()
                                val minLabelY = 30.dp.toPx()
                                val maxLabelY = (size.height - 32.dp.toPx()).coerceAtLeast(minLabelY)
                                projectedGalaxies.sortedBy { it.center.y }.forEach { marker ->
                                    val side = if (marker.center.x > size.width * .62f) -1f else 1f
                                    val labelX = marker.center.x + side * 72.dp.toPx()
                                    var labelY = (marker.center.y - 12.dp.toPx()).coerceIn(minLabelY, maxLabelY)
                                    var attempts = 0
                                    while (
                                        attempts < 7 &&
                                        placed.any {
                                            abs(it.x - labelX) < 104.dp.toPx() &&
                                                abs(it.y - labelY) < 31.dp.toPx()
                                        }
                                    ) {
                                        labelY = (labelY + 29.dp.toPx()).coerceAtMost(maxLabelY)
                                        attempts += 1
                                    }
                                    labelYById[marker.id] = labelY
                                    placed += Offset(labelX, labelY)
                                }
                                projectedGalaxies.forEach { marker ->
                                    val galaxy = galaxies.firstOrNull { it.id == marker.id } ?: return@forEach
                                    val members = groups.members[galaxy.id].orEmpty().size
                                    val tint = galaxyColor(galaxy.colorKey, galaxy.id)
                                    val flip = marker.center.x > size.width * .62f
                                    val side = if (flip) -1f else 1f
                                    val endY = labelYById[marker.id] ?: marker.center.y
                                    val elbow = Offset(
                                        marker.center.x + side * 18.dp.toPx(),
                                        marker.center.y + (endY - marker.center.y) * .62f,
                                    )
                                    val end = Offset(marker.center.x + side * 66.dp.toPx(), endY)
                                    drawLine(tint.copy(alpha = .44f), marker.center, elbow, .52.dp.toPx())
                                    drawLine(tint.copy(alpha = .32f), elbow, end, .52.dp.toPx())
                                    val x = end.x + side * 4.dp.toPx()
                                    namePaint.textAlign = if (flip) Paint.Align.RIGHT else Paint.Align.LEFT
                                    metaPaint.textAlign = namePaint.textAlign
                                    native.drawText(galaxy.name, x, end.y - 2.dp.toPx(), namePaint)
                                    native.drawText("$members ATOMS", x, end.y + 10.dp.toPx(), metaPaint)
                                }
                            }

                            val byAtom = projected.groupBy { it.atom.id }
                            if (multiGalaxyOverview) {
                                val galaxyCenters = projectedGalaxies.associate { it.id to it.center }
                                projected.forEach { star ->
                                    val primary = primaryGalaxyByAtom[star.atom.id]
                                    primaryGalaxies.asSequence()
                                        .filter { star.atom.id in it.atomIds && it.id != primary }
                                        .mapNotNull { galaxy -> galaxyCenters[galaxy.id] }
                                        .forEach { target ->
                                            val path = Path().apply {
                                                moveTo(star.center.x, star.center.y)
                                                quadraticBezierTo(
                                                    (star.center.x + target.x) / 2f,
                                                    minOf(star.center.y, target.y) - 22.dp.toPx(),
                                                    target.x,
                                                    target.y,
                                                )
                                            }
                                            drawPath(
                                                path,
                                                p.gold.copy(alpha = .34f * if (star.atom.id == selectedId) 1f else starDepthOpacity(star.depth)),
                                                style = Stroke(.68.dp.toPx()),
                                            )
                                        }
                                }
                            }
                            val byGroup = projected.groupBy { it.galaxyId }.mapValues { (_, stars) ->
                                stars.associateBy { it.atom.id }
                            }
                            val drawnRelations = HashSet<String>()
                            for (star in projected) {
                                val sameGroup = byGroup[star.galaxyId].orEmpty()
                                for (relationId in star.atom.relations) {
                                    val target = sameGroup[relationId] ?: byAtom[relationId]?.firstOrNull() ?: continue
                                    val pair = if (star.atom.id < target.atom.id) {
                                        star.atom.id + "\u001f" + target.atom.id
                                    } else {
                                        target.atom.id + "\u001f" + star.atom.id
                                    }
                                    val key =
                                        listOf(
                                            star.galaxyId.orEmpty(),
                                            target.galaxyId.orEmpty()
                                        ).sorted().joinToString("\u001f") +
                                            pair
                                    if (drawnRelations.add(key)) {
                                        val relationColor = if (star.galaxyId == null) {
                                            p.line2
                                        } else {
                                            galaxyColor(star.colorKey, star.galaxyId)
                                        }
                                        val style = edgeStyles[me.rerere.rikkahub.data.datastore.graphEdgeKey(
                                            star.atom.id,
                                            target.atom.id
                                        )]
                                        val weight = style?.weight ?: .5f
                                        val lineColor = if (style?.pinned == true) p.gold else relationColor
                                        val overviewFactor = if (multiGalaxyOverview) .62f else 1f
                                        val light = if (star.atom.id == selectedId || target.atom.id == selectedId) {
                                            1f
                                        } else {
                                            .5f * (starDepthOpacity(star.depth) + starDepthOpacity(target.depth))
                                        }
                                        drawLine(
                                            color = lineColor.copy(
                                                alpha =
                                                (if (style?.pinned == true) .8f else .08f + .24f * weight) *
                                                    overviewFactor * light
                                            ),
                                            start = star.center,
                                            end = target.center,
                                            strokeWidth = (
                                                (.5f + weight + if (style?.pinned == true) 1f else 0f) *
                                                    if (multiGalaxyOverview) .82f else 1f
                                                ).dp.toPx(),
                                        )
                                    }
                                }
                            }

                            projected.forEach { star ->
                                val selectedStar = star.atom.id == selectedId
                                val activity = (
                                    ln(1.0 + star.atom.recallCount + star.atom.surfaceCount) /
                                        ln(10.0)
                                    ).toFloat().coerceIn(0f, 1.5f)
                                val activation = star.atom.activation.toFloat().coerceIn(0f, 1f)
                                val importance = (star.atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
                                val depthOpacity = if (selectedStar) 1f else starDepthOpacity(star.depth)
                                val alpha = (
                                    .18f + activation * .38f + activity * .10f + importance * .20f
                                    ).coerceIn(.20f, .94f) * depthOpacity
                                val color = if (star.atom.pinned || selectedStar) {
                                    p.gold
                                } else if (star.galaxyId != null) {
                                    galaxyColor(star.colorKey, star.galaxyId)
                                } else {
                                    p.accent
                                }
                                val displayRadius = star.radius * if (multiGalaxyOverview) .82f else 1.06f
                                val halo = displayRadius * if (selectedStar) {
                                    5f
                                } else if (multiGalaxyOverview) {
                                    3.2f
                                } else {
                                    4.1f
                                }
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        listOf(
                                            color.copy(alpha = (if (selectedStar) {
                                                .34f
                                            } else if (multiGalaxyOverview) {
                                                .13f
                                            } else {
                                                .19f
                                            }) * depthOpacity * depthOpacity),
                                            color.copy(alpha = 0f),
                                        ),
                                        center = star.center,
                                        radius = halo,
                                    ),
                                    radius = halo,
                                    center = star.center,
                                )
                                drawCircle(
                                    Brush.radialGradient(
                                        listOf(
                                            Color.White.copy(alpha = alpha * .92f),
                                            color.copy(alpha = alpha),
                                            p.ink.copy(alpha = alpha * .62f),
                                        ),
                                        center = star.center - Offset(displayRadius * .34f, displayRadius * .38f),
                                        radius = displayRadius * 1.65f,
                                    ),
                                    displayRadius,
                                    star.center,
                                )
                                drawCircle(
                                    color.copy(alpha = alpha * .55f),
                                    displayRadius + .55.dp.toPx(),
                                    star.center,
                                    style = Stroke(.55.dp.toPx()),
                                )
                                if (selectedStar) {
                                    drawCircle(
                                        color = p.gold.copy(alpha = .78f),
                                        radius = displayRadius + 5.dp.toPx(),
                                        center = star.center,
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                                    )
                                }
                            }
                        }
                        if (galaxies.isEmpty() && atoms.isNotEmpty() && selected == null) {
                            IText("游离星 · ${atoms.size}", t.label, Modifier.align(Alignment.BottomStart).padding(16.dp))
                        }
                        if (galaxies.isNotEmpty() && selected == null) {
                            Row(
                                Modifier.align(Alignment.BottomStart).padding(12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (focused != null) {
                                    IText(
                                        focused.name + " · " + groups.members[focused.id].orEmpty().size + " 颗",
                                        t.label,
                                        Modifier.align(Alignment.CenterVertically),
                                        color = galaxyColor(focused.colorKey, focused.id),
                                    )
                                } else {
                                    Mono(
                                        "GLOBAL · ${galaxies.size} GALAXIES · ${groups.unassigned.size} FREE",
                                        micro = true
                                    )
                                }
                            }
                        }
                        if (atoms.isEmpty() || (focused != null && projected.isEmpty() && widthPx > 0)) {
                            IText(
                                "还没有记忆星",
                                t.bodySmall,
                                Modifier.align(androidx.compose.ui.Alignment.Center),
                                color = p.ink2
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = selected != null,
                        enter = fadeIn(tween(if (Infoset.env.reducedMotion) 0 else 140, delayMillis = focusDuration)),
                        exit = fadeOut(tween(0)),
                    ) {
                        selected?.let { atom ->
                            AtomDetails(
                                memoryId = memoryId,
                                atom = atom,
                                modifier = Modifier.fillMaxSize(),
                                onClose = { selectedId = null },
                                onOpenMarkdownSource = onOpenMarkdownSource,
                                onOpenChatSource = onOpenChatSource,
                                onEdit = {
                                    editingId = atom.id
                                    editTopic = atom.topic.orEmpty()
                                    editStatement = atom.statement
                                    editDate =
                                        atom.occurredAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
                                },
                                onDelete = {
                                    onDeleteAtom(atom)
                                    selectedId = null
                                },
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = displayMode == MemoryDisplayMode.ARCHIVE && selected == null,
                    enter = fadeIn(tween(if (Infoset.env.reducedMotion) 0 else 320)),
                    exit = fadeOut(tween(if (Infoset.env.reducedMotion) 0 else 220)),
                ) {
                    MemoryArchiveView(
                        atoms = atoms,
                        galaxies = primaryGalaxies,
                        primaryGalaxyByAtom = primaryGalaxyByAtom,
                        onSelect = { atom, galaxyId ->
                            selectedGalaxy = galaxyId
                            selectedId = atom.id
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (selected == null) {
                    if (focused != null && displayMode == MemoryDisplayMode.SKY) {
                        RoundBack(
                            onBack = { changeGalaxy(null) },
                            label = "返回全部星系",
                            modifier = Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 8.dp),
                        )
                    }
                    MemoryModeSwitch(
                        mode = displayMode,
                        onChange = { next ->
                            if (next == MemoryDisplayMode.ARCHIVE) changeGalaxy(null)
                            if (next == MemoryDisplayMode.SKY) showSafeNotice = false
                            displayMode = next
                        },
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    )
                    if (showSafeNotice && displayMode == MemoryDisplayMode.ARCHIVE) {
                        Column(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(start = 14.dp, end = 14.dp, top = 50.dp)
                                .background(p.paper.copy(alpha = .94f), RoundedCornerShape(14.dp))
                                .testTag("memory.sky.safe.notice")
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            IText(
                                SAFE_FALLBACK_MESSAGE,
                                t.bodySmall,
                                color = p.ink,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                QuietAction(
                                    "重试星图",
                                    onClick = {
                                        renderHealth.clearForRetry()
                                        showSafeNotice = false
                                        displayMode = MemoryDisplayMode.SKY
                                    },
                                    modifier = Modifier.testTag("memory.sky.safe.retry"),
                                )
                                QuietAction(
                                    "关闭",
                                    onClick = { showSafeNotice = false },
                                    modifier = Modifier.testTag("memory.sky.safe.dismiss"),
                                    color = p.ink2,
                                )
                            }
                        }
                    }
                    // The overview's chrome must leave the hit-test tree when AtomDetails owns the screen.
                    overviewChrome()
                }
            }
        }
    }
}

@Composable
internal fun MemoryModeSwitch(
    mode: MemoryDisplayMode,
    onChange: (MemoryDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val thumbX by animateDpAsState(
        targetValue = if (mode == MemoryDisplayMode.SKY) 56.dp else 0.dp,
        animationSpec = tween(if (Infoset.env.reducedMotion) 0 else 220),
        label = "memory mode thumb",
    )
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .background(p.paper.copy(alpha = .64f), shape)
            .padding(2.dp),
    ) {
        Box(
            Modifier
                .offset(x = thumbX)
                .width(56.dp)
                .height(32.dp)
                .background(p.accent.copy(alpha = .14f), shape),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                MemoryDisplayMode.ARCHIVE to "档案",
                MemoryDisplayMode.SKY to "星图",
            ).forEach { (value, label) ->
                val interaction = remember(value) { MutableInteractionSource() }
                Box(
                    Modifier
                        .width(56.dp)
                        .height(32.dp)
                        .testTag(if (value == MemoryDisplayMode.ARCHIVE) "memory.mode.archive" else "memory.mode.sky")
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = { onChange(value) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    IText(
                        label,
                        t.label,
                        color = if (mode == value) p.accent else p.ink2,
                    )
                }
            }
        }
    }
}

@Composable
internal fun MemoryArchiveView(
    atoms: List<MemoryAtom>,
    galaxies: List<MemoryGalaxy>,
    primaryGalaxyByAtom: Map<String, String>,
    onSelect: (MemoryAtom, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = Infoset.type
    val p = Infoset.palette
    val paper = p.base
    val ink = p.ink
    val ink2 = p.ink2
    val line = p.lineFaint
    val free = remember(atoms, primaryGalaxyByAtom) { atoms.filter { it.id !in primaryGalaxyByAtom } }

    FadingColumn(
        modifier = modifier.background(paper).testTag("memory.archive.list"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 68.dp,
            bottom = 28.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item("archive-header") {
            Column(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
                IText("记忆档案", t.section, color = ink)
                Mono("${galaxies.size} GALAXIES · ${atoms.size} ATOMS", color = ink2, micro = true)
            }
        }

        galaxies.forEach { galaxy ->
            val members = atoms.filter { primaryGalaxyByAtom[it.id] == galaxy.id }
            item("galaxy-${galaxy.id}") {
                Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IText(galaxy.name, t.title, Modifier.weight(1f), color = ink)
                        Mono("${members.size} 颗", color = ink2, micro = true)
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp), color = line)
                }
            }
            items(members, key = { "atom-${galaxy.id}-${it.id}" }) { atom ->
                MemoryArchiveRow(
                    atom = atom,
                    tint = galaxyColor(galaxy.colorKey, galaxy.id),
                    ink = ink,
                    ink2 = ink2,
                    line = line,
                    onClick = { onSelect(atom, galaxy.id) },
                )
            }
        }

        if (free.isNotEmpty()) {
            item("free-header") {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IText("游离星", t.title, Modifier.weight(1f), color = ink)
                        Mono("${free.size} 颗", color = ink2, micro = true)
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp), color = line)
                }
            }
            items(free, key = { "free-${it.id}" }) { atom ->
                MemoryArchiveRow(
                    atom = atom,
                    tint = p.accent.copy(alpha = .82f),
                    ink = ink,
                    ink2 = ink2,
                    line = line,
                    onClick = { onSelect(atom, null) },
                )
            }
        }
    }
}

@Composable
private fun MemoryArchiveRow(
    atom: MemoryAtom,
    tint: Color,
    ink: Color,
    ink2: Color,
    line: Color,
    onClick: () -> Unit,
) {
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    Row(
        Modifier
            .fillMaxWidth()
            .testTag("memory.archive.atom/${atom.id}")
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(tint, RoundedCornerShape(50)))
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 10.dp)) {
            IText(
                atom.topic?.takeIf(String::isNotBlank)
                    ?: atom.statement.lineSequence().firstOrNull()?.take(42).orEmpty().ifBlank { "原子记忆" },
                t.title.copy(fontSize = t.title.fontSize * .90f),
                color = ink,
                maxLines = 1,
            )
            IText(atom.statement, t.bodySmall, color = ink2, maxLines = 2)
        }
        Mono(
            atom.occurredAt?.let {
                Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString()
            } ?: "未知",
            color = ink2,
            micro = true,
        )
    }
    HorizontalDivider(color = line.copy(alpha = .72f))
}

@Composable
internal fun AtomDetails(
    memoryId: String,
    atom: MemoryAtom,
    modifier: Modifier,
    onClose: () -> Unit,
    onOpenMarkdownSource: (memoryId: String, path: String) -> Unit,
    onOpenChatSource: (String, String?) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val zone = remember { ZoneId.systemDefault() }
    val detailScroll = key(atom.id) { rememberScrollState() }

    Column(
        modifier
            .fillMaxSize()
            .testTag("memory.atom.details/${atom.id}")
            .background(p.base)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundBack(onBack = onClose, label = "返回星图")
            IText("记忆详情", t.label, Modifier.weight(1f), color = p.ink2, maxLines = 1)
            when {
                atom.sourceKind != "MARKDOWN" && atom.state != MemoryAtomState.TOMBSTONED ->
                    QuietAction("编辑", onEdit)
                atom.sourceKind == "MARKDOWN" && !atom.sourceRef.isNullOrBlank() ->
                    TextButton(
                        onClick = { onOpenMarkdownSource(atom.memoryId, atom.sourceRef!!) },
                        modifier = Modifier.testTag("memory.atom.editSource"),
                    ) {
                        Text(
                            text = "编辑来源",
                            style = t.action,
                            color = p.accent,
                        )
                    }
            }
        }
        HorizontalDivider(color = p.lineFaint)

        Column(
            Modifier
                .weight(1f)
                .fadingScroll(detailScroll)
                .padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            IText(
                atom.topic?.takeIf(String::isNotBlank) ?: "原子记忆",
                t.title,
                color = if (atom.pinned) p.gold else p.accent,
                maxLines = 4,
            )
            IText(atom.statement, t.body)

            if (atom.state != MemoryAtomState.TOMBSTONED) {
                MemoryGalaxyMembershipEditor(
                    memoryId = memoryId,
                    atom = atom,
                    modifier = Modifier.fillMaxWidth(),
                    primaryOnly = true,
                )
            } else {
                IText("已删除记忆", t.label, color = p.ink2)
            }

            val counters = "浮现 ${atom.surfaceCount} · 主动召回 ${atom.recallCount} · 激活 ${"%.2f".format(atom.activation)}"
            IText(counters, t.label)
            atom.importance?.let { importance ->
                IText("重要性 ${"%.2f".format(importance.coerceIn(0.0, 1.0))}", t.label)
            }
            atom.occurredAt?.let { occurred ->
                Mono(
                    "发生于 " + Instant.ofEpochMilli(occurred).atZone(zone).toLocalDate().toString(),
                    micro = true,
                )
            } ?: Mono("发生时间未知", micro = true)

            atom.sourceSummary?.takeIf { it.isNotBlank() }?.let { source ->
                IText("来源 · $source", t.bodySmall)
            }
            atom.sourceExcerpt?.takeIf { it.isNotBlank() && it != atom.statement }?.let { excerpt ->
                IText(excerpt, t.bodySmall)
            }
            me.rerere.rikkahub.ui.pages.assistant.detail.AtomVectorRebindControl(memoryId, atom)
        }

        HorizontalDivider(color = p.lineFaint)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            atom.sourceRef
                ?.takeIf { atom.sourceKind == "CHAT" && atom.state != MemoryAtomState.TOMBSTONED && it.isNotBlank() }
                ?.let { source ->
                    val conversationId = source.substringBefore('#')
                    val messageId = source.substringAfter('#', "").takeIf(String::isNotBlank)
                    QuietAction("来源消息", { onOpenChatSource(conversationId, messageId) })
                }
            atom.sourceRef
                ?.takeIf { atom.sourceKind == "MARKDOWN" && it.isNotBlank() }
                ?.let { sourcePath ->
                    QuietAction("来源文档", { onOpenMarkdownSource(atom.memoryId, sourcePath) })
                }
            if (atom.sourceKind != "MARKDOWN" && atom.state != MemoryAtomState.TOMBSTONED) {
                QuietAction("删除", onDelete, color = p.signal)
            }
        }
    }
}

@Composable
internal fun MemoryAtomEditDialog(
    atom: MemoryAtom,
    onDismiss: () -> Unit,
    onSave: (MemoryAtom) -> Unit,
) {
    val p = Infoset.palette
    val t = Infoset.type
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    var topic by remember(atom.id) { mutableStateOf(atom.topic.orEmpty()) }
    var statement by remember(atom.id) { mutableStateOf(atom.statement) }
    var date by
        remember(atom.id) {
            mutableStateOf(
                atom.occurredAt?.let {
                    Instant.ofEpochMilli(it).atZone(zone).toLocalDate()
                }
            )
        }

    SoftwareAlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.paper,
        title = { IText("编辑记忆星", t.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = topic,
                    onValueChange = { topic = it },
                    label = { IText("标题 / 主题", t.bodySmall) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = statement,
                    onValueChange = { statement = it },
                    label = { IText("正文", t.bodySmall) },
                    minLines = 3,
                    maxLines = 7,
                )
                QuietAction(
                    date?.let { "发生日期 · $it" } ?: "发生日期 · 未知",
                    {
                        val seed = date ?: LocalDate.now(zone)
                        DatePickerDialog(
                            context,
                            { _, year, month, day ->
                                date = LocalDate.of(year, month + 1, day)
                            },
                            seed.year,
                            seed.monthValue - 1,
                            seed.dayOfMonth,
                        ).show()
                    },
                )
                if (date != null) QuietAction("清除日期", { date = null })
            }
        },
        confirmButton = {
            QuietAction(
                "保存",
                {
                    val next = statement.trim()
                    if (next.isNotEmpty()) {
                        onSave(
                            atom.copy(
                                statement = next,
                                topic = topic.trim().takeIf(String::isNotEmpty),
                                occurredAt =
                                date
                                    ?.atStartOfDay(zone)
                                    ?.toInstant()
                                    ?.toEpochMilli(),
                            )
                        )
                    }
                },
                enabled = statement.isNotBlank(),
            )
        },
        dismissButton = { QuietAction("取消", onDismiss) },
    )
}

private const val ARM_TURN = 10.053096f // 3.2π in the R1 atlas

private fun spiralRadius(progress: Float): Float = exp(.22f * ARM_TURN * (progress - 1f))

private fun projectMemoryAtom(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    firstTime: Long,
    lastTime: Long,
    coreId: String?,
    origin: GalaxyWorldPoint,
    localScale: Float,
    galaxyId: String?,
    colorKey: String?,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): ProjectedMemoryStar {
    if (atom.id == coreId) {
        val (center, depthScale) = projectGalaxyPoint(
            x = origin.x,
            y = origin.y,
            z = origin.z,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
        )
        return ProjectedMemoryStar(
            atom = atom,
            center = center,
            radius = memoryStarRadius(atom, depthScale, core = true) * starLocalRadiusScale(localScale),
            depth = rotatedDepth(origin.x, origin.y, origin.z, yaw, pitch),
            galaxyId = galaxyId,
            colorKey = colorKey,
        )
    }

    val atomTime = memoryVisualTime(atom)
    val timeProgress = if (lastTime > firstTime) {
        ((atomTime - firstTime).toDouble() / (lastTime - firstTime).toDouble()).toFloat().coerceIn(0f, 1f)
    } else {
        if (count <= 1) 0f else index.toFloat() / (count - 1).toFloat()
    }

    val radial = spiralRadius(timeProgress)
    val branch = (index and 1) * PI.toFloat()
    val spin = timeProgress * ARM_TURN
    val jitterKey = galaxyId?.let { "$it\u001f${atom.id}" } ?: atom.id
    val angleJitter = hashSigned(jitterKey, 0x13C6EF37) * .24f
    val radialJitter = hashSigned(jitterKey, 0x4A39B70D) * (.025f + radial * .07f)
    val r = (radial + radialJitter).coerceIn(.04f, 1f)
    val angle = branch + spin + angleJitter
    val localX = cos(angle) * r
    val localZ = sin(angle) * r
    val localY = hashSigned(jitterKey, 0x5F356495) * (.018f + r * .045f)
    val world = if (galaxyId == null) {
        GalaxyWorldPoint(
            origin.x + localX * localScale,
            origin.y + localY * localScale,
            origin.z + localZ * localScale,
        )
    } else {
        galaxyLocalToWorld(
            galaxyId = galaxyId,
            origin = origin,
            localX = localX * localScale,
            localY = localY * localScale,
            localZ = localZ * localScale,
        )
    }

    val (center, depthScale) = projectGalaxyPoint(
        x = world.x,
        y = world.y,
        z = world.z,
        width = width,
        height = height,
        yaw = yaw,
        pitch = pitch,
        zoom = zoom,
    )
    return ProjectedMemoryStar(
        atom = atom,
        center = center,
        radius = memoryStarRadius(atom, depthScale, core = false) * starLocalRadiusScale(localScale),
        depth = rotatedDepth(world.x, world.y, world.z, yaw, pitch),
        galaxyId = galaxyId,
        colorKey = colorKey,
    )
}

private fun projectUnassignedAtom(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): ProjectedMemoryStar {
    val base = if (count <= 1) 0f else index.toFloat() / count.toFloat()
    val angle = base * PI.toFloat() * 2f + hashSigned(atom.id, 0x24A9B55D) * .20f
    val r = .94f + hashSigned(atom.id, 0x6D5A56A9) * .07f
    val x = cos(angle) * r
    val z = sin(angle) * r
    val y = hashSigned(atom.id, 0x37F4A7C1) * .16f
    val (center, depthScale) = projectGalaxyPoint(
        x = x,
        y = y,
        z = z,
        width = width,
        height = height,
        yaw = yaw,
        pitch = pitch,
        zoom = zoom,
    )
    return ProjectedMemoryStar(
        atom = atom,
        center = center,
        radius = memoryStarRadius(atom, depthScale, core = false) * .82f,
        depth = rotatedDepth(x, y, z, yaw, pitch),
        galaxyId = null,
        colorKey = null,
    )
}

private fun galaxyLocalToWorld(
    galaxyId: String,
    origin: GalaxyWorldPoint,
    localX: Float,
    localY: Float,
    localZ: Float,
): GalaxyWorldPoint {
    val inclination = .48f + hash01(galaxyId, 0x2156A33) * .62f
    val rotation = hash01(galaxyId, 0x73B9C5D) * PI.toFloat() * 2f

    val y1 = localY * cos(inclination) - localZ * sin(inclination)
    val z1 = localY * sin(inclination) + localZ * cos(inclination)
    val x2 = localX * cos(rotation) - z1 * sin(rotation)
    val z2 = localX * sin(rotation) + z1 * cos(rotation)
    return GalaxyWorldPoint(
        x = origin.x + x2,
        y = origin.y + y1,
        z = origin.z + z2,
    )
}

private fun galaxyWorldCenter(galaxyId: String, index: Int, count: Int): GalaxyWorldPoint {
    if (count <= 1) return GalaxyWorldPoint(0f, 0f, 0f)
    val angle = index * 2.399963f
    val ring = .53f + .20f * ((index * .618034f) % 1f)
    return GalaxyWorldPoint(
        x = cos(angle) * ring,
        y = hashSigned(galaxyId, 0x66A4C217) * .08f,
        z = sin(angle) * ring,
    )
}

private fun galaxyLocalScale(count: Int): Float = when {
    count <= 1 -> .96f
    count == 2 -> .47f
    count <= 4 -> .34f
    else -> .27f
}

private fun starLocalRadiusScale(localScale: Float): Float =
    (.76f + localScale * .28f).coerceIn(.78f, 1f)

private fun galaxyColor(colorKey: String?, fallbackKey: String): Color {
    val named = colorKey?.trim()?.lowercase()
    return when (named) {
        "gold", "amber", "金" -> Color(0xFFC8AE6A)
        "ice", "cyan", "冰" -> Color(0xFF75B6D7)
        "violet", "purple", "紫" -> Color(0xFFB0A7D5)
        "silver", "银" -> Color(0xFFA5B8E8)
        "blue", "cobalt", "蓝" -> Color(0xFF6F9CFF)
        else -> {
            val palette = listOf(
                Color(0xFF6F9CFF),
                Color(0xFF75B6D7),
                Color(0xFFA5B8E8),
                Color(0xFFC8AE6A),
                Color(0xFF7FA4C4),
                Color(0xFFB0A7D5),
            )
            palette[(colorKey ?: fallbackKey).hashCode().ushr(1) % palette.size]
        }
    }
}

private fun projectGalaxyPoint(
    x: Float,
    y: Float,
    z: Float,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): Pair<Offset, Float> {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val x1 = x * cy + z * sy
    val z1 = -x * sy + z * cy

    val cp = cos(pitch)
    val sp = sin(pitch)
    val y1 = y * cp - z1 * sp
    val z2 = y * sp + z1 * cp

    val perspective = 2.75f
    val depthScale = perspective / (perspective - z2)
    val screenScale = min(width, height) * .43f * zoom * depthScale
    return Offset(
        x = width / 2f + x1 * screenScale,
        y = height / 2f + y1 * screenScale,
    ) to depthScale
}

private fun rotatedDepth(x: Float, y: Float, z: Float, yaw: Float, pitch: Float): Float {
    val cy = cos(yaw)
    val sy = sin(yaw)
    val z1 = -x * sy + z * cy
    return y * sin(pitch) + z1 * cos(pitch)
}

private fun memoryStarRadius(atom: MemoryAtom, depthScale: Float, core: Boolean): Float {
    val activity = (
        ln(1.0 + atom.recallCount + atom.surfaceCount) /
            ln(10.0)
        ).toFloat().coerceIn(0f, 1.6f)
    val importance = (atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
    val tierBonus = when {
        core -> 2.4f
        atom.pinned || importance >= .90f -> 1.8f
        importance >= .70f -> .9f
        else -> 0f
    }
    return (
        1.8f +
            atom.activation.toFloat().coerceIn(0f, 1f) * 2.1f +
            importance * 2.5f +
            activity * .95f +
            tierBonus
        ) * depthScale.coerceIn(.72f, 1.38f)
}

private fun memoryVisualTime(atom: MemoryAtom): Long =
    atom.occurredAt ?: atom.importedAt ?: atom.createdAt

private fun hashSigned(value: String, salt: Int): Float = hash01(value, salt) * 2f - 1f

private fun hash01(value: String, salt: Int): Float {
    var x = value.hashCode() xor salt
    x = x xor (x ushr 16)
    x *= -0x7a143595
    x = x xor (x ushr 13)
    x *= -0x3d4d51cb
    x = x xor (x ushr 16)
    return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
}

internal fun memoryPrimaryGalaxyByAtom(galaxies: List<MemoryGalaxy>): Map<String, String> =
    buildMap {
        val canonical = primaryMemoryGalaxies(galaxies)
        val ordered = (canonical + galaxies.filter { it.status == "ACTIVE" }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))).distinctBy { it.id }
        ordered.forEach { galaxy ->
            galaxy.atomIds.forEach { atomId -> putIfAbsent(atomId, galaxy.id) }
        }
    }

/** The memory universe always enters a galaxy from the overview before selecting a star. */
internal fun memoryStarMapShouldOpenGalaxy(focusedGalaxyId: String?, hitGalaxyId: String?): Boolean =
    focusedGalaxyId == null && hitGalaxyId != null

/**
 * Vertical drag is a camera-orbit gesture:
 * positive screen Y (finger down) raises the viewpoint toward the galaxy's top face;
 * negative screen Y (finger up) lowers it through edge-on toward the bottom face.
 */
internal fun memoryPitchAfterVerticalDrag(currentPitch: Float, dragY: Float): Float =
    (currentPitch + dragY / 420f) % (2f * kotlin.math.PI.toFloat())

/**
 * Horizontal drag is a camera-orbit gesture:
 * positive screen X (finger right) moves the viewpoint toward the galaxy's left face;
 * negative screen X (finger left) moves the viewpoint toward the right face.
 */
internal fun memoryYawAfterHorizontalDrag(currentYaw: Float, dragX: Float): Float =
    currentYaw - dragX / 360f

/** Focused-galaxy orbit follows the same perceived drag direction as the overview. */
internal fun memoryGalaxyDragComponent(drag: Float, focused: Boolean): Float =
    if (focused) -drag else drag

/**
 * P7 parity seam: calls the legacy projection path without changing old MemoryStarMap behavior.
 * Kept internal so JVM tests can compare the new draw-phase projector against the real legacy math.
 */
internal data class P7LegacyProjectedStar(
    val x: Float,
    val y: Float,
    val radius: Float,
    val depth: Float,
)

internal fun p7LegacyProjectGalaxyMember(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    firstTime: Long,
    lastTime: Long,
    coreId: String?,
    galaxyId: String,
    galaxyIndex: Int,
    galaxyCount: Int,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): P7LegacyProjectedStar {
    val projected =
        projectMemoryAtom(
            atom = atom,
            index = index,
            count = count,
            firstTime = firstTime,
            lastTime = lastTime,
            coreId = coreId,
            origin = galaxyWorldCenter(galaxyId, galaxyIndex, galaxyCount),
            localScale = galaxyLocalScale(galaxyCount),
            galaxyId = galaxyId,
            colorKey = null,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
        )
    return P7LegacyProjectedStar(
        x = projected.center.x,
        y = projected.center.y,
        radius = projected.radius,
        depth = projected.depth,
    )
}

internal fun p7LegacyProjectDrifting(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    width: Float,
    height: Float,
    yaw: Float,
    pitch: Float,
    zoom: Float,
): P7LegacyProjectedStar {
    val projected =
        projectUnassignedAtom(
            atom = atom,
            index = index,
            count = count,
            width = width,
            height = height,
            yaw = yaw,
            pitch = pitch,
            zoom = zoom,
        )
    return P7LegacyProjectedStar(
        x = projected.center.x,
        y = projected.center.y,
        radius = projected.radius,
        depth = projected.depth,
    )
}
