package me.rerere.rikkahub.ui.pages.software.universe

import android.os.Trace
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.MemoryUniverseViewModel
import me.rerere.rikkahub.ui.pages.software.AtomDetails
import me.rerere.rikkahub.ui.pages.software.MemoryArchiveView
import me.rerere.rikkahub.ui.pages.software.MemoryAtomEditDialog
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.MemoryModeSwitch
import me.rerere.rikkahub.ui.pages.software.SAFE_FALLBACK_MESSAGE
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.memoryPrimaryGalaxyByAtom
import me.rerere.rikkahub.ui.pages.software.shouldStartMemoryArchive
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.Mono
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.RoundBack
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf

@Composable
fun MemoryUniverseScreen(
    memoryId: String,
    modifier: Modifier = Modifier,
    onOpenMarkdownSource: (String, String) -> Unit = { _, _ -> },
    onOpenChatSource: (String, String?) -> Unit = { _, _ -> },
    onUpdateAtom: (MemoryAtom) -> Unit = {},
    onDeleteAtom: (MemoryAtom) -> Unit = {},
    overviewChrome: @Composable BoxScope.() -> Unit = {},
) {
    val vm: MemoryUniverseViewModel =
        koinViewModel(
            key = "memory-universe-v2/$memoryId",
            parameters = { parametersOf(memoryId) },
        )
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val galaxyService = koinInject<MemoryGalaxyService>()
    val eventRunner = koinInject<EventRunner>()
    val context = LocalContext.current
    val health = remember(context) { SkyRenderHealth(context) }
    val layoutCache =
        remember(context.filesDir, memoryId) {
            GalaxyLayoutCache.forMemory(context.filesDir, memoryId)
        }
    val fallback =
        remember(memoryId, settings.memoryUniverseSafeView) {
            shouldStartMemoryArchive(
                settings.memoryUniverseSafeView,
                health.consecutiveUnfinishedCount(),
            )
        }

    SoftwareVisualHost {
        ObservationSurface {
            val palette = Infoset.palette
            val type = Infoset.type
            val env = Infoset.env
            val density = LocalDensity.current.density
            val camera = rememberUniverseCamera(memoryId)
            val hitIndex = remember(memoryId) { HitIndex() }
            val motion = remember(memoryId) { MotionState() }
            val jank = rememberJankBudgetController()
            TrackUniverseJank(jank)

            var width by remember { mutableIntStateOf(0) }
            var height by remember { mutableIntStateOf(0) }
            var focused by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var selectedId by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var editingId by remember { mutableStateOf<String?>(null) }
            var mode by
                rememberSaveable(memoryId) {
                    mutableStateOf(if (fallback) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY)
                }
            var safeNotice by rememberSaveable(memoryId) { mutableStateOf(fallback) }
            var renderAttempt by remember(memoryId) { mutableIntStateOf(0) }
            var renderedAttempt by remember(memoryId) { mutableIntStateOf(-1) }
            var labelEpoch by remember(memoryId) { mutableIntStateOf(0) }
            var labels by remember(memoryId) { mutableStateOf<List<PositionedLabel>>(emptyList()) }

            val selected =
                remember(snapshot.atoms, selectedId) {
                    snapshot.atoms.firstOrNull { it.id == selectedId }
                }
            val archiveGalaxies =
                remember(snapshot.version) {
                    snapshot.activeGalaxies.map { galaxy ->
                        MemoryGalaxy(
                            id = galaxy.id,
                            memoryId = galaxy.memoryId,
                            name = galaxy.name,
                            description = galaxy.description,
                            colorKey = galaxy.colorKey,
                            createdByActorId = "memory-universe-v2",
                            createdAt = galaxy.createdAt,
                            updatedAt = galaxy.updatedAt,
                            atomIds = snapshot.membersByGalaxy[galaxy.id].orEmpty().toSet(),
                            seedKey = galaxy.seedKey,
                            status = galaxy.status,
                            revision = galaxy.revision,
                        )
                    }
                }
            val primaryByAtom =
                remember(archiveGalaxies) { memoryPrimaryGalaxyByAtom(archiveGalaxies) }

            val currentFocusGalaxyId by
                produceState<String?>(
                    initialValue = null,
                    memoryId,
                    snapshot.version,
                    galaxyService,
                ) {
                    value =
                        runCatching {
                            galaxyService.seedRole(memoryId, "current_focus")?.id
                        }.getOrNull()
                }
            val overviewInputs by
                produceState(
                    initialValue =
                        OverviewSceneInputs(
                            currentFocusGalaxyId = currentFocusGalaxyId,
                            nowMillis = System.currentTimeMillis(),
                        ),
                    snapshot.version,
                    currentFocusGalaxyId,
                    layoutCache,
                ) {
                    val prepared =
                        withContext(Dispatchers.Default) {
                            val bridges = Coupling.bridgeCandidates(snapshot)
                            Triple(
                                bridges,
                                Coupling.revision(bridges),
                                galaxyLayoutRequests(snapshot),
                            )
                        }
                    val positions =
                        withContext(Dispatchers.IO) {
                            layoutCache.resolve(
                                requests = prepared.third,
                                couplings = prepared.first,
                                couplingRevision = prepared.second,
                            )
                        }
                    value =
                        OverviewSceneInputs(
                            galaxyPositions = positions,
                            currentFocusGalaxyId = currentFocusGalaxyId,
                            nowMillis = System.currentTimeMillis(),
                            bridges = prepared.first,
                        )
                }

            LaunchedEffect(memoryId, galaxyService, eventRunner) {
                galaxyService.ensureUniverseBootstrap(memoryId)
                withContext(Dispatchers.Default) {
                    runCatching { eventRunner.run(memoryId) }
                        .onFailure { Log.w("MemoryUniverse", "v2 event projection failed", it) }
                }
            }
            LaunchedEffect(memoryId, settings.memoryUniverseSafeView) {
                if (
                    shouldStartMemoryArchive(
                        settings.memoryUniverseSafeView,
                        health.consecutiveUnfinishedCount(),
                    )
                ) {
                    mode = MemoryDisplayMode.ARCHIVE
                    safeNotice = true
                }
            }

            val sceneMode =
                if (focused == null) UniverseSceneMode.OVERVIEW else UniverseSceneMode.FOCUSED
            val scene by
                produceState<Scene?>(
                    initialValue = null,
                    snapshot.version,
                    width,
                    height,
                    sceneMode,
                    focused,
                    overviewInputs,
                ) {
                    value =
                        withContext(Dispatchers.Default) {
                            Trace.beginSection("MemoryUniverse.SceneBuild")
                            try {
                                SceneBuilder.build(
                                    snapshot,
                                    UniverseViewport(width.toFloat(), height.toFloat()),
                                    sceneMode,
                                    focused,
                                    overviewInputs =
                                        overviewInputs.takeIf {
                                            sceneMode == UniverseSceneMode.OVERVIEW
                                        },
                                )
                            } finally {
                                Trace.endSection()
                            }
                        }
                }
            val budget =
                remember(snapshot.atoms.size, focused, env.lowGpu, env.thermalSevere, jank.degraded) {
                    RenderBudgetPolicy.forScene(
                        totalAtomCount = snapshot.atoms.size,
                        focused = focused != null,
                        lowGpu = env.lowGpu,
                        thermalSevere = env.thermalSevere,
                        jankDegraded = jank.degraded,
                    )
                }

            LaunchedEffect(memoryId, mode) {
                if (mode == MemoryDisplayMode.SKY) {
                    health.markPending()
                    renderAttempt += 1
                }
            }
            LaunchedEffect(mode, renderAttempt, width, height, scene) {
                val attempt = renderAttempt
                if (
                    mode == MemoryDisplayMode.SKY &&
                    attempt > 0 &&
                    attempt != renderedAttempt &&
                    width > 0 &&
                    height > 0 &&
                    scene != null
                ) {
                    withFrameNanos { }
                    withFrameNanos { }
                    if (renderAttempt == attempt && mode == MemoryDisplayMode.SKY) {
                        health.markRendered()
                        renderedAttempt = attempt
                    }
                }
            }

            LaunchedEffect(scene, width, height, labelEpoch, density) {
                val current = scene ?: return@LaunchedEffect
                if (mode != MemoryDisplayMode.SKY || width <= 0 || height <= 0) {
                    labels = emptyList()
                    return@LaunchedEffect
                }
                delay(LabelLayout.IDLE_LAYOUT_DELAY_MS)
                if (!motion.moving) {
                    labels =
                        withContext(Dispatchers.Default) {
                            layoutLabels(current, camera, width.toFloat(), height.toFloat(), density)
                        }
                }
            }

            fun leaveGalaxy() {
                selectedId = null
                focused = null
                camera.resetTarget()
                labelEpoch += 1
            }

            BackHandler(enabled = selected != null || focused != null) {
                if (selected != null) selectedId = null else leaveGalaxy()
            }

            editingId?.let { id ->
                snapshot.atoms.firstOrNull { it.id == id }?.let { atom ->
                    MemoryAtomEditDialog(
                        atom = atom,
                        onDismiss = { editingId = null },
                        onSave = {
                            onUpdateAtom(it)
                            editingId = null
                        },
                    )
                }
            }

            Box(modifier.fillMaxSize().background(palette.base)) {
                val currentScene = scene
                if ((mode == MemoryDisplayMode.SKY || selected != null) && currentScene != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .testTag("memory.galaxy.canvas")
                            .onSizeChanged {
                                width = it.width
                                height = it.height
                            }
                            .universePointerInput(
                                camera = camera,
                                hitIndex = hitIndex,
                                focusedGalaxyId = focused,
                                enabled = selected == null && mode == MemoryDisplayMode.SKY,
                                onGalaxyHit = { index ->
                                    currentScene.galaxyIds.getOrNull(index)?.let {
                                        focused = it
                                        selectedId = null
                                        labelEpoch += 1
                                    }
                                },
                                onStarHit = { index ->
                                    selectedId = currentScene.starAtomIds.getOrNull(index)
                                },
                                onGestureStart = {
                                    motion.moving = true
                                    labels = emptyList()
                                },
                                onGestureEnd = {
                                    motion.moving = false
                                    labelEpoch += 1
                                },
                            )
                            .universeRenderer(
                                scene = currentScene,
                                camera = camera,
                                hitIndex = hitIndex,
                                palette = palette.toUniverseRenderPalette(),
                                budget = budget,
                                selectedAtomId = { selectedId },
                                moving = { motion.moving },
                                lowGpu = env.lowGpu,
                            ),
                    ) {
                        if (selected == null) {
                            GalaxyLabels(currentScene, labels)
                            if (focused != null) {
                                RoundBack(
                                    onBack = ::leaveGalaxy,
                                    label = "返回全部星系",
                                    modifier =
                                        Modifier
                                            .align(Alignment.TopStart)
                                            .padding(start = 10.dp, top = 8.dp),
                                )
                            }
                            val footer =
                                if (focused == null) {
                                    "GLOBAL · ${currentScene.galaxyIds.size} GALAXIES · ${snapshot.driftingAtoms.size} FREE"
                                } else {
                                    val index = currentScene.galaxyIds.indexOf(focused)
                                    if (index >= 0) {
                                        "${currentScene.galaxyNames[index]} · ${currentScene.galaxyMemberCounts[index]} 颗"
                                    } else {
                                        ""
                                    }
                                }
                            Mono(
                                footer,
                                micro = true,
                                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                            )
                        }
                    }
                }

                if (mode == MemoryDisplayMode.ARCHIVE && selected == null) {
                    MemoryArchiveView(
                        atoms = snapshot.atoms,
                        galaxies = archiveGalaxies,
                        primaryGalaxyByAtom = primaryByAtom,
                        onSelect = { atom, _ -> selectedId = atom.id },
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                selected?.let { atom ->
                    AtomDetails(
                        memoryId = memoryId,
                        atom = atom,
                        modifier = Modifier.fillMaxSize(),
                        onClose = { selectedId = null },
                        onOpenMarkdownSource = onOpenMarkdownSource,
                        onOpenChatSource = onOpenChatSource,
                        onEdit = { editingId = atom.id },
                        onDelete = {
                            onDeleteAtom(atom)
                            selectedId = null
                        },
                    )
                }

                if (selected == null) {
                    MemoryModeSwitch(
                        mode = mode,
                        onChange = { next ->
                            if (next == MemoryDisplayMode.ARCHIVE) leaveGalaxy()
                            if (next == MemoryDisplayMode.SKY) safeNotice = false
                            mode = next
                        },
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                    )
                    if (safeNotice && mode == MemoryDisplayMode.ARCHIVE) {
                        Column(
                            Modifier
                                .align(Alignment.TopCenter)
                                .padding(start = 14.dp, end = 14.dp, top = 50.dp)
                                .background(
                                    palette.paper.copy(alpha = 0.94f),
                                    RoundedCornerShape(14.dp),
                                )
                                .testTag("memory.sky.safe.notice")
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            IText(SAFE_FALLBACK_MESSAGE, type.bodySmall, color = palette.ink)
                            QuietAction(
                                "重试星图",
                                onClick = {
                                    health.clearForRetry()
                                    safeNotice = false
                                    mode = MemoryDisplayMode.SKY
                                },
                                modifier = Modifier.testTag("memory.sky.safe.retry"),
                            )
                        }
                    }
                    jank.message?.let {
                        Mono(
                            it,
                            micro = true,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                        )
                    }
                    overviewChrome()
                }
            }
        }
    }
}

private class MotionState {
    @Volatile
    var moving: Boolean = false
}

private fun layoutLabels(
    scene: Scene,
    camera: UniverseCamera,
    width: Float,
    height: Float,
    density: Float,
): List<PositionedLabel> {
    val projection = ProjectionBuffer()
    UniverseProjection.project(
        scene,
        width,
        height,
        camera.yaw,
        camera.pitch,
        camera.zoom,
        camera.targetX,
        camera.targetY,
        camera.targetZ,
        projection,
    )
    val blocked = ArrayList<LabelRect>(scene.starAtomIds.size + scene.galaxyIds.size)
    scene.galaxyIds.indices.forEach { index ->
        val r = max(14f * density, projection.galaxyHitRadius[index] * 0.14f)
        blocked +=
            LabelRect(
                projection.galaxyX[index] - r,
                projection.galaxyY[index] - r,
                projection.galaxyX[index] + r,
                projection.galaxyY[index] + r,
            )
    }
    scene.starAtomIds.indices.forEach { index ->
        val r = max(18f * density, projection.starRadius[index] * 2.2f)
        blocked +=
            LabelRect(
                projection.starX[index] - r,
                projection.starY[index] - r,
                projection.starX[index] + r,
                projection.starY[index] + r,
            )
    }
    val candidates =
        scene.galaxyIds.indices.map { index ->
            LabelCandidate(
                id = scene.galaxyIds[index],
                anchorX = projection.galaxyX[index],
                anchorY = projection.galaxyY[index],
                width = 112f * density,
                height = 30f * density,
                priority = scene.galaxyIds.size - index,
            )
        }
    return LabelLayout.layout(
        candidates,
        LabelRect(6f * density, 28f * density, width - 6f * density, height - 38f * density),
        blocked,
        8f * density,
    )
}

@Composable
private fun BoxScope.GalaxyLabels(
    scene: Scene,
    labels: List<PositionedLabel>,
) {
    val palette = Infoset.palette
    val type = Infoset.type
    Canvas(Modifier.fillMaxSize()) {
        labels.forEach { label ->
            drawLine(
                palette.line2.copy(alpha = 0.32f),
                Offset(label.anchorX, label.anchorY),
                Offset(
                    (label.rect.left + label.rect.right) / 2f,
                    (label.rect.top + label.rect.bottom) / 2f,
                ),
                0.52.dp.toPx(),
            )
        }
    }
    labels.forEach { label ->
        val index = scene.galaxyIds.indexOf(label.id)
        if (index < 0) return@forEach
        Column(
            Modifier
                .offset {
                    IntOffset(label.rect.left.roundToInt(), label.rect.top.roundToInt())
                }
                .width(112.dp)
                .height(30.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            IText(scene.galaxyNames[index], type.label, color = palette.ink, maxLines = 1)
            Mono(
                "${scene.galaxyMemberCounts[index]} ATOMS",
                color = palette.ink2,
                micro = true,
            )
        }
    }
}
