package me.rerere.rikkahub.ui.pages.software.universe

import android.os.Trace
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.ui.pages.memory.universe.readAtomSourcePreviews
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.ChangeInspectorReadModel
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveActions
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveFilter
import me.rerere.rikkahub.ui.pages.memory.universe.MemoryUniverseViewModel
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareDockInset
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.SAFE_FALLBACK_MESSAGE
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import me.rerere.rikkahub.ui.pages.software.rememberLensTravel
import me.rerere.rikkahub.ui.pages.software.shouldStartMemoryArchive
import me.rerere.rikkahub.ui.pages.software.universe.events.EventDirector
import me.rerere.rikkahub.ui.pages.software.universe.events.EventDirectorInput
import me.rerere.rikkahub.ui.pages.software.universe.events.ExtinguishAnchor
import me.rerere.rikkahub.ui.pages.software.universe.events.ExtinguishSessionTracker
import me.rerere.rikkahub.ui.pages.software.universe.events.ExtinguishVisual
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaAnimationSpec
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaFramePolicy
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaFrameVisibility
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaPlaybackReceipt
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaPlaybackTimeline
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyPhenomenonKind
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyPhenomenonProgress
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyIdleMotionAllowed
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaHitIndex
import me.rerere.rikkahub.ui.pages.software.universe.events.PhenomenaReadModel
import me.rerere.rikkahub.ui.pages.software.universe.events.RecentPhenomenaSheet
import me.rerere.rikkahub.ui.pages.software.universe.manage.GalaxyManageSheet
import me.rerere.rikkahub.ui.pages.software.visual.DayPalette
import me.rerere.rikkahub.ui.pages.software.visual.IText
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.pages.software.visual.NightPalette
import me.rerere.rikkahub.ui.pages.software.visual.ObservationSurface
import me.rerere.rikkahub.ui.pages.software.visual.QuietAction
import me.rerere.rikkahub.ui.pages.software.visual.SearchCapsule
import me.rerere.rikkahub.ui.pages.software.visual.SearchHeader
import me.rerere.rikkahub.ui.pages.software.visual.archivePaper
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@Composable
fun MemoryUniverseScreen(
    memoryId: String,
    modifier: Modifier = Modifier,
    initialArchive: Boolean = false,
    reviewEntry: Boolean = false,
    axisRoot: Boolean = false,
    playerActor: kotlin.uuid.Uuid? = null,
    sourceActor: kotlin.uuid.Uuid? = null,
    onReviewGalaxy: (String) -> Unit = {},
    initialGovernanceEntry: GovernanceEntry? = null,
    onOpenMarkdownSource: (String, String) -> Unit = { _, _ -> },
    onOpenChatSource: (String, String?) -> Unit = { _, _ -> },
    onUpdateAtom: (MemoryAtom) -> Unit = {},
    onDeleteAtom: (MemoryAtom) -> Unit = {},
    initialAtomId: String? = null,
    onCloseInitialAtom: (() -> Unit)? = null,
    overviewChrome: @Composable BoxScope.() -> Unit = {},
) {
    val vm: MemoryUniverseViewModel =
        koinViewModel(
            key = if (reviewEntry) "memory-review-v2/$memoryId" else "memory-universe-v2/$memoryId",
            parameters = { parametersOf(memoryId) },
        )
    val snapshot by vm.snapshot.collectAsStateWithLifecycle()
    val latestNebulae by vm.latestNebulae.collectAsStateWithLifecycle()
    val settingsStore = koinInject<SettingsStore>()
    val settings by settingsStore.settingsFlow.collectAsStateWithLifecycle()
    val memoryPolicy = settings.memoryUniversePolicies[memoryId] ?: MemoryUniversePolicy()
    val galaxyService = koinInject<MemoryGalaxyService>()
    val archiveActions = koinInject<ArchiveActions>()
    val atomEditService = koinInject<MemoryAtomEditService>()
    val sourceDatabase = koinInject<AppDatabase>()
    val sourceAtoms = koinInject<AtomicMemoryRepository>()
    val sourceChats = koinInject<ConversationRepository>()
    val sourceFiles = koinInject<MemoryRepository>()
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
        val archiveNight = LocalDarkMode.current || Infoset.palette.night
        val archiveGround = archivePaper(if (archiveNight) NightPalette else DayPalette).sheet
        LaunchedEffect(memoryId, reviewEntry) {
            if (reviewEntry) {
                vm.clearArchiveSelection()
                vm.updateArchiveSearchQuery("")
                vm.updateArchiveFilter(ArchiveFilter.REVIEW_GALAXIES)
            }
        }
        ObservationSurface {
            val palette = Infoset.palette
            val type = Infoset.type
            val env = Infoset.env
            val density = LocalDensity.current.density
            val camera = rememberUniverseCamera(memoryId)
            val archiveList = rememberLazyListState()
            val openChapters = rememberOpenChapters(memoryId)
            var firstGalaxy by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var archivePose by remember(memoryId) { mutableStateOf<CameraPose?>(null) }
            val focusManager = LocalFocusManager.current
            val searchButton = remember { FocusRequester() }
            var toolbarHeight by remember { mutableIntStateOf(0) }
            var footerHeight by remember { mutableIntStateOf(0) }
            // The lyric face must retain the measured detail aperture even after its footer leaves.
            var recordDetailFooterHeight by rememberSaveable(memoryId) { mutableIntStateOf(0) }
            var crossing by remember(memoryId) { mutableStateOf<AtlasTransfer?>(null) }
            val hitIndex = remember(memoryId) { HitIndex() }
            val motion = remember(memoryId) { MotionState() }
            val pressedStar = remember(memoryId) { mutableStateOf<String?>(null) }
            val flightRuntime = remember(memoryId) { FlightRuntime() }
            val scope = rememberCoroutineScope()
            val jank = rememberJankBudgetController()
            TrackUniverseJank(jank)
            val phenomenaHitIndex = remember(memoryId) { PhenomenaHitIndex() }
            val nebulaHitIndex = remember(memoryId) { NebulaHitIndex() }
            val extinguishTracker = remember(memoryId) { ExtinguishSessionTracker() }
            val eventProgressState = remember(memoryId) { mutableFloatStateOf(0f) }
            val extinguishState = remember(memoryId) { mutableStateOf<List<ExtinguishVisual>>(emptyList()) }
            val night = palette.base.luminance() < .4f

            var width by remember { mutableIntStateOf(0) }
            var height by remember { mutableIntStateOf(0) }
            var focused by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var selectedId by rememberSaveable(memoryId, initialAtomId) { mutableStateOf<String?>(initialAtomId) }
            var editingId by remember { mutableStateOf<String?>(null) }
            var archiveReaderId by rememberSaveable(memoryId, initialAtomId) { mutableStateOf<String?>(initialAtomId) }
            val archiveReader =
                rememberSaveable(memoryId, archiveReaderId, saver = ScrollState.Saver) { ScrollState(0) }
            var mode by
                rememberSaveable(memoryId, initialArchive) {
                    mutableStateOf(
                        if (fallback || initialArchive) {
                            MemoryDisplayMode.ARCHIVE
                        } else {
                            MemoryDisplayMode.SKY
                        }
                    )
                }
            val enoughSpace = remember(snapshot.version, mode) {
                val heap = Runtime.getRuntime()
                mode != MemoryDisplayMode.SKY || snapshot.canBuildSky(heap.maxMemory() - heap.totalMemory() + heap.freeMemory())
            }
            val showAtlas = enoughSpace && (mode == MemoryDisplayMode.SKY || crossing != null)
            val archiveState = if (mode == MemoryDisplayMode.ARCHIVE || crossing != null)
                vm.archiveState.collectAsStateWithLifecycle().value else remember(memoryId) {
                    me.rerere.rikkahub.ui.pages.memory.universe.ArchiveUiState.empty(memoryId)
                }
            var safeNotice by rememberSaveable(memoryId) { mutableStateOf(fallback) }
            LaunchedEffect(enoughSpace) {
                if (!enoughSpace) {
                    crossing = null
                    mode = MemoryDisplayMode.ARCHIVE
                    safeNotice = true
                }
            }
            var renderAttempt by remember(memoryId) { mutableIntStateOf(0) }
            var renderedAttempt by remember(memoryId) { mutableIntStateOf(-1) }
            var labelEpoch by remember(memoryId) { mutableIntStateOf(0) }
            var labels by remember(memoryId) { mutableStateOf<List<PositionedLabel>>(emptyList()) }
            var ambientEpoch by remember(memoryId) { mutableIntStateOf(0) }
            var overviewReturnPose by remember(memoryId) { mutableStateOf<CameraPose?>(null) }
            var focusLens by remember(memoryId) { mutableStateOf<GalaxyLens?>(null) }
            var neighbours by remember(memoryId) { mutableStateOf<List<SkyNeighbour>>(emptyList()) }
            val currentNeighbours = remember(neighbours, snapshot.activeGalaxies) {
                val active = snapshot.activeGalaxies.mapTo(hashSetOf()) { it.id }
                neighbours.filter { it.id in active }
            }
            var entryPose by remember(memoryId) { mutableStateOf<CameraPose?>(null) }
            var returnStart by remember(memoryId) { mutableStateOf<CameraPose?>(null) }
            var settleAt by remember(memoryId) { mutableStateOf<CameraPose?>(null) }
            var outgoing by remember(memoryId) { mutableStateOf<GalaxyPassage?>(null) }
            var previewGalaxyId by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var reviewVisible by remember(memoryId) { mutableStateOf(false) }
            var searchOpen by rememberSaveable(memoryId) { mutableStateOf(false) }
            var searchQuery by rememberSaveable(memoryId) { mutableStateOf("") }
            var searchResults by remember(memoryId) { mutableStateOf<List<UniverseSearchResult>>(emptyList()) }
            var pendingGalaxyEntryId by remember(memoryId) { mutableStateOf<String?>(null) }
            var pendingAtomNavigation by remember(memoryId) { mutableStateOf<PendingAtomNavigation?>(null) }
            var searchHighlightId by remember(memoryId) { mutableStateOf<String?>(null) }
            var archiveActionError by remember(memoryId) { mutableStateOf<String?>(null) }
            var governanceEntry by remember(memoryId, initialGovernanceEntry) { mutableStateOf(initialGovernanceEntry) }
            var managedGalaxyId by remember(memoryId) { mutableStateOf<String?>(null) }
            var renameGalaxyId by rememberSaveable(memoryId) { mutableStateOf<String?>(null) }
            var playedEventIds by remember(memoryId) { mutableStateOf<Set<String>>(emptySet()) }
            var activeEventId by remember(memoryId) { mutableStateOf<String?>(null) }
            var overlappingStars by remember(memoryId, focused) { mutableStateOf<List<String>>(emptyList()) }
            var phenomenaSheetOpen by remember(memoryId) { mutableStateOf(false) }
            var selectedNebulaFingerprint by remember(memoryId) { mutableStateOf<String?>(null) }
            val phenomenonFrames = remember(memoryId) { MutableStateFlow<PhenomenaFrameVisibility?>(null) }
            val phenomenonFrame by phenomenonFrames.collectAsStateWithLifecycle()
            val playbackReceipt = remember(memoryId) { PhenomenaPlaybackReceipt() }

            val selected =
                remember(snapshot.atoms, selectedId) {
                    snapshot.atoms.firstOrNull { it.id == selectedId }
                }
            val selectedCoreContext =
                remember(
                    snapshot.version,
                    selectedId,
                    focused,
                    mode,
                    archiveState.currentGalaxyGroupContext,
                    settings.graphEdgeStyles[memoryId],
                ) {
                    selectedId?.let { atomId ->
                        detailCoreContext(
                            snapshot = snapshot,
                            atomId = atomId,
                            preferredGalaxyId =
                            if (mode == MemoryDisplayMode.ARCHIVE) {
                                archiveState.currentGalaxyGroupContext
                            } else {
                                focused
                            },
                            graphEdgeStyles = settings.graphEdgeStyles[memoryId].orEmpty(),
                        )
                    } ?: DetailCoreContext(null, null)
                }
            val previewGalaxy =
                remember(snapshot.activeGalaxies, previewGalaxyId) {
                    snapshot.activeGalaxies.firstOrNull { it.id == previewGalaxyId }
                }

            LaunchedEffect(searchQuery, snapshot.version, focused) {
                val query = searchQuery
                searchResults = if (query.isBlank()) {
                    emptyList()
                } else {
                    val scopeId = focused
                    withContext(Dispatchers.Default) {
                        UniverseSearch.search(snapshot, query, galaxiesOnly = scopeId == null, withinGalaxy = scopeId)
                    }
                }
            }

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
                    showAtlas,
                ) {
                    if (!showAtlas || snapshot.version == 0L) {
                        value = OverviewSceneInputs()
                        return@produceState
                    }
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

            LaunchedEffect(memoryId, galaxyService, eventRunner, env.active, showAtlas, memoryPolicy.eventsEnabled) {
                galaxyService.ensureUniverseBootstrap(memoryId)
                if (!env.active || !showAtlas || !memoryPolicy.eventsEnabled) return@LaunchedEffect
                // Let the first frame settle before scanning recent event history.
                kotlinx.coroutines.delay(900L)
                vm.phenomenonSources.collect {
                    try {
                        withContext(Dispatchers.Default) { eventRunner.run(memoryId) }
                    } catch (cancel: kotlinx.coroutines.CancellationException) {
                        throw cancel
                    } catch (failure: Exception) {
                        Log.w("MemoryUniverse", "v2 event projection failed", failure)
                    }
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

            // Prepare the matching archive before the book is touched. A locate-and-return
            // operation owns its original archive until the reader closes.
            LaunchedEffect(focused, archiveReaderId, snapshot.version, mode) {
                if (archiveReaderId != null || reviewEntry) return@LaunchedEffect
                val current = focused
                if (current != null && snapshot.version != 0L && snapshot.activeGalaxies.none { it.id == current }) {
                    focused = null
                    camera.applyPose(overviewReturnPose ?: OVERVIEW_HOME)
                }
                if (firstGalaxy != focused) {
                    firstGalaxy = focused
                    archiveList.requestScrollToItem(0)
                }
                vm.showArchiveScope(firstGalaxy)
            }
            val sceneMode =
                if (focused == null) UniverseSceneMode.OVERVIEW else UniverseSceneMode.FOCUSED
            val focusedSceneInputs =
                remember(snapshot.version, settings.graphEdgeStyles[memoryId]) {
                    FocusedSceneInputs(
                        graphEdgeStyles = settings.graphEdgeStyles[memoryId].orEmpty(),
                        nowMillis = System.currentTimeMillis(),
                    )
                }
            // Keep drawing the old level until both projections are ready, then move once.
            val buildingId = focused
            val buildingMode = sceneMode
            val scene by
                produceState<Scene?>(
                    initialValue = null,
                    snapshot.version,
                    width,
                    height,
                    buildingMode,
                    buildingId,
                    overviewInputs,
                    focusedSceneInputs,
                    showAtlas,
                ) {
                    if (!showAtlas || width <= 0 || height <= 0 || snapshot.version == 0L) {
                        value = null
                        return@produceState
                    }
                    val built =
                        withContext(Dispatchers.Default) {
                            Trace.beginSection("MemoryUniverse.SceneBuild")
                            try {
                                SceneBuilder.build(
                                    snapshot,
                                    UniverseViewport(width.toFloat(), height.toFloat()),
                                    buildingMode,
                                    buildingId,
                                    overviewInputs =
                                    overviewInputs.takeIf {
                                        buildingMode == UniverseSceneMode.OVERVIEW
                                    },
                                    focusedInputs =
                                    focusedSceneInputs.takeIf {
                                        buildingMode == UniverseSceneMode.FOCUSED
                                    },
                                ).also { ready ->
                                    if (ready.localDisc && ready.starAtomIds.isNotEmpty() &&
                                        !env.lowGpu && !env.thermalSevere && !jank.degraded
                                    ) {
                                        FocusedGalaxyLight.prepare()
                                    }
                                }
                            } finally {
                                Trace.endSection()
                            }
                        }
                    val previous = value
                    val entering = entryPose
                    val leaving = returnStart
                    val interrupted = outgoing
                    outgoing = if (previous != null && previous.mode != built.mode &&
                        (entering != null || leaving != null) && env.active && !env.reducedMotion &&
                        !env.thermalSevere && pendingAtomNavigation == null && pendingGalaxyEntryId == null
                    ) {
                        val departure = UniverseCamera().apply { applyPose(camera.pose()) }
                        GalaxyPassage(previous, built, departure, camera, env.lowGpu || jank.degraded).also {
                            it.continueReverse(interrupted)
                        }
                    } else {
                        null
                    }
                    // Switch coordinate systems and camera in the same frame as the new scene.
                    if (built.localDisc && entering != null) {
                        // Both views start with the same bearing; only the destination may turn.
                        val lens = focusLens
                        val end = lens?.closeUp(entering) ?: entering
                        val start = lens?.let { it.inside(it.focused(entering)) } ?: end
                        camera.applyPose(if (outgoing == null) end else start)
                        settleAt = end
                        entryPose = null
                    } else if (built.mode == UniverseSceneMode.OVERVIEW && leaving != null) {
                        val previousId = previous?.focusedGalaxyId
                        val lens = previousId?.let { GalaxyLens.from(built, it) }
                        focusLens = lens
                        val destination = overviewReturnPose ?: OVERVIEW_HOME
                        val start = lens?.overview(leaving) ?: destination
                        camera.applyPose(if (outgoing == null) destination else start)
                        settleAt = destination
                        returnStart = null
                    }
                    value = built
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

            // A frame is valid only for the current scene and event revision.
            // This includes the actual optical shift, catalogue path and camera.
            val currentEventFrame = phenomenonFrame?.takeIf {
                it.scene === scene && it.events == snapshot.events
            }

            val nebulaVisuals =
                remember(latestNebulae, snapshot.pendingProposals, snapshot.version) {
                    NebulaReadModel.build(
                        analyzerNebulae = latestNebulae,
                        pendingProposals = snapshot.pendingProposals,
                        snapshot = snapshot,
                    )
                }
            val eventMotionDisabled = !env.active || env.reducedMotion || !budget.eventAnimationAllowed
            val blockedStructuralGalaxyIds =
                remember(snapshot.reviewGalaxies, snapshot.archivedGalaxies) {
                    (snapshot.reviewGalaxies.map { it.id } + snapshot.archivedGalaxies.map { it.id }).toSet()
                }
            val eventPlan =
                remember(
                    snapshot.events,
                    snapshot.version,
                    currentEventFrame,
                    eventMotionDisabled,
                    memoryPolicy.eventsEnabled,
                    playedEventIds,
                    activeEventId,
                    blockedStructuralGalaxyIds,
                ) {
                    EventDirector.plan(
                        EventDirectorInput(
                            events = snapshot.events,
                            visibleAtomIds = emptySet(),
                            visibleGalaxyIds = emptySet(),
                            renderedMarkerIds = currentEventFrame?.markerIds.orEmpty(),
                            renderableEventIds = currentEventFrame?.renderableIds.orEmpty(),
                            now = System.currentTimeMillis(),
                            reducedMotion = eventMotionDisabled,
                            eventsEnabled = memoryPolicy.eventsEnabled,
                            playedEventIds = playedEventIds,
                            activeEventId = activeEventId,
                            blockedStructuralGalaxyIds = blockedStructuralGalaxyIds,
                            galaxyByAtomId =
                            snapshot.activeMembershipsByAtom
                                .mapValues { (_, memberships) -> memberships.firstOrNull()?.galaxyId }
                                .mapNotNull { (atomId, galaxyId) -> galaxyId?.let { atomId to it } }
                                .toMap(),
                        )
                    )
                }
            val recentPhenomena =
                remember(snapshot.events, snapshot.atoms, snapshot.activeGalaxies) {
                    PhenomenaReadModel.presentAll(
                        events = snapshot.events,
                        atomLabels = if (snapshot.events.isEmpty()) emptyMap() else snapshot.atoms.associate { it.id to atomDetailTitle(it) },
                        galaxyLabels = snapshot.activeGalaxies.associate { it.id to it.name },
                    )
                }
            val selectedNebula =
                remember(nebulaVisuals, selectedNebulaFingerprint) {
                    nebulaVisuals.firstOrNull { it.fingerprint == selectedNebulaFingerprint }
                }

            val playing = eventPlan.playing
            val clearSky =
                overlappingStars.isEmpty() && mode == MemoryDisplayMode.SKY && !phenomenaSheetOpen && !searchOpen &&
                    governanceEntry == null && managedGalaxyId == null && renameGalaxyId == null && previewGalaxyId == null &&
                    selectedNebulaFingerprint == null && crossing == null && outgoing == null &&
                    entryPose == null && returnStart == null && settleAt == null && scene?.mode == sceneMode
            LaunchedEffect(eventPlan.markSeenNow) {
                vm.markEventsSeen(eventPlan.markSeenNow)
            }

            LaunchedEffect(
                mode,
                selectedId,
                playing?.id,
                scene,
                clearSky,
                motion.moving,
                phenomenaSheetOpen,
                eventMotionDisabled,
                memoryPolicy.eventsEnabled,
                env.active,
            ) {
                val event = playing ?: run {
                    activeEventId = null
                    return@LaunchedEffect
                }
                if (
                    !PhenomenaFramePolicy.allowed(
                        active = env.active,
                        reducedMotion = env.reducedMotion,
                        eventsEnabled = memoryPolicy.eventsEnabled,
                        eventAnimationAllowed = budget.eventAnimationAllowed,
                        hasPlaying = true,
                        cameraMoving = motion.moving,
                        skyVisible = clearSky,
                        detailOpen = selectedId != null,
                    )
                ) {
                    activeEventId = null
                    return@LaunchedEffect
                }
                val currentScene = scene ?: return@LaunchedEffect
                fun readyOnCurrentFrame(): Boolean = phenomenonFrames.value?.let {
                    it.scene === currentScene && it.events == snapshot.events && event.id in it.renderableIds
                } == true
                if (!readyOnCurrentFrame()) return@LaunchedEffect

                playbackReceipt.begin(event.id)
                activeEventId = event.id
                eventProgressState.floatValue = 0f
                val duration = PhenomenaAnimationSpec.durationMillis(event).coerceAtLeast(1L) * 2L
                try {
                    val timeline = PhenomenaPlaybackTimeline(duration, withFrameNanos { it })
                    while (activeEventId == event.id && !motion.moving && readyOnCurrentFrame()) {
                        val frame = withFrameNanos { it }
                        if (activeEventId != event.id || motion.moving || !readyOnCurrentFrame()) break
                        // Even intermittent/stalling draws cannot hold the
                        // user's idle input indefinitely. Leave it unread.
                        if (timeline.deadlineExceeded(frame)) break
                        val progress = eventProgressState.floatValue
                        if (playbackReceipt.acknowledged(event.id, progress)) {
                            if (progress >= 1f) {
                                if (playbackReceipt.completed(event.id)) {
                                    playedEventIds = playedEventIds + event.id
                                    vm.markSeen(event.id)
                                }
                                break
                            }
                            // Advance only after a real draw; a slow painter
                            // still receives the whole acknowledged interval.
                            eventProgressState.floatValue = timeline.nextAfterPaint(progress, frame)
                        } else if (timeline.stalledWaitingForPaint(frame)) {
                            break
                        }
                    }
                } finally {
                    if (activeEventId == event.id) {
                        activeEventId = null
                        playbackReceipt.cancel()
                    }
                }
            }

            LaunchedEffect(scene, snapshot.version, width, height, mode, env.active, motion.moving,
                env.reducedMotion, env.lowGpu, env.thermalSevere) {
                val current = scene
                if (current == null || width <= 0 || height <= 0 || mode != MemoryDisplayMode.SKY ||
                    !env.active || motion.moving) {
                    extinguishTracker.reset()
                    extinguishState.value = emptyList()
                    return@LaunchedEffect
                }
                val projection = ProjectionBuffer()
                UniverseProjection.project(
                    scene = current,
                    width = width.toFloat(),
                    height = height.toFloat(),
                    yaw = camera.yaw,
                    pitch = camera.pitch,
                    zoom = camera.zoom,
                    targetX = camera.targetX,
                    targetY = camera.targetY,
                    targetZ = camera.targetZ,
                    out = projection,
                )
                val anchors =
                    current.starAtomIds.indices
                        .filter { projection.starVisible[it].toInt() != 0 }
                        .associate { index ->
                            val atomId = current.starAtomIds[index]
                            atomId to
                                ExtinguishAnchor(
                                    atomId = atomId,
                                    center = Offset(projection.starX[index], projection.starY[index]),
                                    radius = projection.starRadius[index].coerceAtLeast(2f),
                                )
                        }
                // Scope/culling changes are not deletion. Only actual removal
                // from the memory library may create this short-lived trace.
                val currentIds = snapshot.atoms.mapTo(hashSetOf()) { it.id }
                val sceneScope = current.mode.name + ":" + current.focusedGalaxyId + ":" + width + "x" + height
                var visuals =
                    extinguishTracker.update(
                        currentAtomIds = currentIds,
                        currentProjected = anchors,
                        now = System.currentTimeMillis(),
                        reducedMotion = env.reducedMotion,
                        lowGpu = env.lowGpu || env.thermalSevere,
                        sceneScope = sceneScope,
                    )
                extinguishState.value = visuals
                while (visuals.isNotEmpty()) {
                    withFrameNanos { }
                    visuals =
                        extinguishTracker.update(
                            currentAtomIds = currentIds,
                            currentProjected = anchors,
                            now = System.currentTimeMillis(),
                            reducedMotion = env.reducedMotion,
                            lowGpu = env.lowGpu || env.thermalSevere,
                        sceneScope = sceneScope,
                        )
                    extinguishState.value = visuals
                }
            }

            fun interruptEventForCamera() {
                // Interruptions leave the event unread and do not spend a session slot.
                activeEventId = null
                playbackReceipt.cancel()
                eventProgressState.floatValue = 1f
            }

            fun stopFlight() {
                flightRuntime.token += 1L
                flightRuntime.job?.cancel()
                flightRuntime.job = null
                flightRuntime.highlightJob?.cancel()
                flightRuntime.highlightJob = null
                motion.moving = false
                searchHighlightId = null
            }

            fun flyCamera(
                destination: CameraPose,
                durationMs: Long = InfosetMotion.LONG.toLong(),
                galaxy: Boolean = false,
                onComplete: () -> Unit = {},
            ) {
                interruptEventForCamera()
                stopFlight()
                val flight =
                    CameraFlight(
                        start = outgoing?.takeIf { galaxy && it.incoming.localDisc }?.let {
                            focusLens?.focused(it.departure.pose())
                        } ?: camera.pose(),
                        end = destination,
                        durationMs = durationMs,
                        reducedMotion = env.reducedMotion,
                        galaxy = galaxy,
                    )
                if (env.reducedMotion) {
                    outgoing = null
                    camera.applyPose(flight.sample(0L).pose)
                    labelEpoch += 1
                    onComplete()
                    return
                }

                val token = ++flightRuntime.token
                motion.moving = true
                labels = emptyList()
                flightRuntime.job =
                    scope.launch {
                        val startNanos = withFrameNanos { it }
                        while (flightRuntime.token == token) {
                            val now = withFrameNanos { it }
                            val elapsed = (now - startNanos) / 1_000_000L
                            val sample = flight.sample(elapsed)
                            val layer = outgoing
                            val lens = focusLens
                            val local = layer?.incoming?.localDisc == true
                            camera.applyPose(if (local && lens != null) lens.inside(sample.pose) else sample.pose)
                            if (layer != null && lens != null) {
                                layer.departure.applyPose(
                                    if (layer.previous.localDisc) {
                                        lens.inside(lens.focused(sample.pose))
                                    } else {
                                        lens.overview(sample.pose)
                                    }
                                )
                                val travel = (elapsed.toFloat() / durationMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
                                layer.advance(travel)
                            }
                            if (sample.finished) {
                                if (flightRuntime.token == token) {
                                    flightRuntime.job = null
                                    outgoing = null
                                    motion.moving = false
                                    labelEpoch += 1
                                    onComplete()
                                }
                                break
                            }
                        }
                    }
            }

            fun returnToOverview() {
                if (focused == null) return
                interruptEventForCamera()
                stopFlight()
                selectedId = null
                entryPose = null
                settleAt = null
                returnStart = if (scene?.localDisc == true) camera.pose() else null
                focused = null
            }

            var passage by remember(memoryId) { mutableStateOf<SpecimenFlight?>(null) }
            var restoreStar by remember(memoryId) { mutableStateOf<String?>(null) }
            var archiveOrigin by remember(memoryId) { mutableStateOf<AtlasAddress?>(null) }
            // Only the originating occurrence may reclaim focus, and only on the first layout.
            LaunchedEffect(archiveOrigin, selectedId, mode) {
                if (archiveOrigin != null && selectedId == null && mode == MemoryDisplayMode.ARCHIVE) {
                    withFrameNanos { }
                    archiveOrigin = null
                }
            }
            val sky = mode == MemoryDisplayMode.SKY
            val allowPassage = sky && env.atlasMotion && !safeNotice && !jank.degraded && crossing == null
            val specimen = passage?.takeIf {
                allowPassage && it.atomId == selected?.id && it.scene === scene &&
                    it.scene.sourceVersion == snapshot.version &&
                    it.scene.viewport == UniverseViewport(width.toFloat(), height.toFloat())
            }

            val player = playerActor != null && archiveReaderId == null && !reviewEntry && !safeNotice
            val recordAperture = player && focused != null && recordDetailFooterHeight > 0
            val recordShift by animateFloatAsState(
                if (recordAperture) RecordViewportPolicy.verticalShift(height, toolbarHeight, recordDetailFooterHeight) else 0f,
                if (env.atlasMotion && !jank.degraded) tween(280) else snap(),
                label = "唱片视野重心",
            )

            // Keep the stylus in the open upper-right quadrant. Transform the input,
            // semantics and drawing together. Leave the distant sky fixed.
            val sceneShiftX by animateFloatAsState(
                if (recordAperture && specimen == null && selected == null && crossing == null)
                    -.085f * min(width, height) else 0f,
                if (env.atlasMotion && !jank.degraded) tween(280) else snap(),
                label = "星核横向重心",
            )

            fun finishReading() {
                if (sky) restoreStar = selectedId else archiveReaderId = null
                passage = null
                selectedId = null
            }

            fun closeDetail() {
                if (initialAtomId != null && onCloseInitialAtom != null) { onCloseInitialAtom(); return }
                if (specimen == null) finishReading() else specimen.returning = true
            }

            LaunchedEffect(specimen, passage) {
                val old = passage ?: return@LaunchedEffect
                if (specimen == null) {
                    if (old.returning && old.atomId == selectedId) finishReading() else passage = null
                }
            }

            fun returnToReader() {
                val id = archiveReaderId ?: return
                interruptEventForCamera()
                stopFlight()
                pendingAtomNavigation = null
                pendingGalaxyEntryId = null
                entryPose = null
                returnStart = null
                settleAt = null
                outgoing = null
                passage = null
                crossing = null
                focused = firstGalaxy?.takeIf { key -> snapshot.activeGalaxies.any { it.id == key } }
                mode = MemoryDisplayMode.ARCHIVE
                camera.applyPose(archivePose ?: overviewReturnPose ?: OVERVIEW_HOME)
                selectedId = id.takeIf { snapshot.atoms.any { atom -> atom.id == id } }
                if (selectedId == null) archiveReaderId = null
            }

            fun startAtomEntry(atomId: String) {
                if (sky && archiveReaderId == atomId) {
                    returnToReader()
                    return
                }
                interruptEventForCamera()
                stopFlight()
                ambientEpoch += 1
                crossing = null
                outgoing = null
                val current = scene
                passage = if (allowPassage && current != null && current.mode == sceneMode &&
                    current.sourceVersion == snapshot.version && current.focusedGalaxyId == focused
                ) {
                    SpecimenFlight.from(current, atomId, camera.pose(), recordShift)
                } else {
                    null
                }
                selectedId = atomId
            }

            fun startGalaxyEntry(galaxyId: String) {
                if (focused != null) {
                    pendingGalaxyEntryId = galaxyId
                    returnToOverview()
                    return
                }
                val current = scene
                if (current == null || current.mode != UniverseSceneMode.OVERVIEW) {
                    pendingGalaxyEntryId = galaxyId
                    return
                }
                val index = current.galaxyIds.indexOf(galaxyId)
                if (index < 0) return
                pendingGalaxyEntryId = null
                // Keep the bearing the user just chose, on both a tap and a pinch (1242).
                val lens = GalaxyLens.from(current, galaxyId, presentRecord = false) ?: return
                stopFlight()
                interruptEventForCamera()
                overviewReturnPose = camera.pose()
                neighbours = current.neighboursOf(index)
                focusLens = lens
                returnStart = null
                entryPose = camera.pose()
                focused = galaxyId
                selectedId = null
                labels = emptyList()
                labelEpoch += 1
            }

            val idleSkyInputAllowed = sky && clearSky && selected == null &&
                activeEventId == null && !motion.moving && !searchOpen
            val animateSky = idleSkyInputAllowed && env.atlasMotion && !jank.degraded
            val starlightClock = rememberSkyLight(animateSky)
            SkyTilt(camera, animateSky && settings.displaySetting.skyParallax, focused != null)
            UniverseAmbientRotationEffect(
                enabled = sky && clearSky && selected == null && activeEventId == null,
                moving = motion.moving,
                interactionEpoch = ambientEpoch,
                onFrame = camera::ambientRotate,
            )

            LaunchedEffect(memoryId, mode) {
                if (mode == MemoryDisplayMode.SKY && enoughSpace) {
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

            LaunchedEffect(focused, scene, pendingGalaxyEntryId) {
                val request = pendingGalaxyEntryId ?: return@LaunchedEffect
                val current = scene ?: return@LaunchedEffect
                if (focused == null && current.mode == UniverseSceneMode.OVERVIEW) {
                    startGalaxyEntry(request)
                }
            }

            LaunchedEffect(scene, focused, pendingAtomNavigation, settleAt) {
                settleAt?.let { pose ->
                    settleAt = null
                    if (outgoing != null && pendingAtomNavigation == null && pendingGalaxyEntryId == null &&
                        !motion.moving) {
                        flyCamera(
                            pose,
                            SKY_SETTLE_MS.toLong(),
                            galaxy = true,
                        )
                    }
                }
                val request = pendingAtomNavigation ?: return@LaunchedEffect
                if (request.galaxyId != focused) return@LaunchedEffect
                val current = scene ?: return@LaunchedEffect
                if (
                    (focused == null && current.mode != UniverseSceneMode.OVERVIEW) ||
                    (focused != null &&
                        (current.mode != UniverseSceneMode.FOCUSED || current.focusedGalaxyId != focused))
                ) {
                    return@LaunchedEffect
                }
                val starIndex = current.starAtomIds.indexOf(request.atomId)
                pendingAtomNavigation = null
                if (starIndex < 0) {
                    if (request.atomId == archiveReaderId) {
                        returnToReader()
                        return@LaunchedEffect
                    }
                    selectedId = request.atomId
                    return@LaunchedEffect
                }
                val destination =
                    camera.pose().copy(
                        zoom = max(camera.zoom, 2.08f),
                        targetX = current.starWorldX[starIndex],
                        targetY = current.starWorldY[starIndex],
                        targetZ = current.starWorldZ[starIndex],
                    )
                flyCamera(destination) {
                    searchHighlightId = request.atomId
                    flightRuntime.highlightJob?.cancel()
                    flightRuntime.highlightJob =
                        scope.launch {
                            delay(1_500L)
                            if (searchHighlightId == request.atomId) {
                                searchHighlightId = null
                                if (request.atomId != archiveReaderId) selectedId = request.atomId
                            }
                        }
                }
            }

            val measurer = rememberTextMeasurer()
            val labelStyle = type.label.copy(fontSize = 12.sp, lineHeight = 16.sp)
            LaunchedEffect(
                scene,
                mode,
                toolbarHeight,
                footerHeight,
                width,
                height,
                labelEpoch,
                density,
                env.fontScale,
                previewGalaxyId,
            ) {
                val current = scene ?: return@LaunchedEffect
                if (mode != MemoryDisplayMode.SKY || current.mode != UniverseSceneMode.OVERVIEW || width <= 0 ||
                    height <= 0) {
                    labels = emptyList()
                    return@LaunchedEffect
                }
                delay(LabelLayout.IDLE_LAYOUT_DELAY_MS)
                if (!motion.moving) {
                    val metrics = measureGalaxyLabels(current, width, measurer, labelStyle)
                    val pose = camera.pose()
                    labels =
                        withContext(Dispatchers.Default) {
                            layoutLabels(
                                scene = current,
                                camera = pose,
                                width = width.toFloat(),
                                height = height.toFloat(),
                                density = density,
                                metrics = metrics,
                                top = toolbarHeight,
                                bottom = footerHeight,
                                selectedGalaxyId = previewGalaxyId,
                            )
                        }
                }
            }

            val tabBackdrop = if (android.os.Build.VERSION.SDK_INT >= 33 && env.atlasMotion &&
                !jank.degraded && selected == null && !searchOpen && (focused == null || !sky)
            ) {
                rememberHazeState()
            } else {
                null
            }
            val capture = if (tabBackdrop == null) Modifier else Modifier.hazeSource(tabBackdrop)
            val canTransfer = env.active && !env.reducedMotion && !env.thermalSevere && !safeNotice && selected == null
            val transfer = crossing?.takeIf {
                // A jank budget change must not discard a partially visible transition.
                env.active && !env.reducedMotion && !env.thermalSevere && selected == null &&
                    it.scene.sourceVersion == snapshot.version && it.width == width && it.height == height
            }
            val quickMode = animateFloatAsState(
                if (sky) 1f else 0f,
                if (env.reducedMotion || env.thermalSevere || !env.active) snap() else tween(420),
                label = "Atlas single layer transition"
            )
            val fallbackTransition = if (transfer != null || selected != null) {
                Modifier
            } else {
                Modifier.graphicsLayer {
                    val remaining = if (sky) 1f - quickMode.value else quickMode.value
                    alpha = 1f - remaining * .68f
                    translationY = (if (sky) -12.dp.toPx() else 16.dp.toPx()) * remaining
                }
            }
            LaunchedEffect(transfer, crossing) {
                if (transfer == null) crossing = null
            }

            var restoreSearchFocus by remember { mutableStateOf(false) }
            fun closeSearch() {
                focusManager.clearFocus()
                searchOpen = false
                searchQuery = ""
                restoreSearchFocus = sky && selected == null
            }

            var lastSkyScene by remember(memoryId) { mutableStateOf<Scene?>(null) }
            LaunchedEffect(scene, sky) {
                if (sky && scene?.sourceVersion == snapshot.version) lastSkyScene = scene
            }
            fun changeMode(next: MemoryDisplayMode) {
                if (mode == next) return
                val current = scene ?: lastSkyScene
                ambientEpoch += 1
                focusManager.clearFocus()
                searchOpen = false
                searchQuery = ""
                crossing = transfer ?: if (
                    canTransfer && width > 0 && height > 0 && current != null &&
                    current.mode == sceneMode && current.sourceVersion == snapshot.version
                ) {
                    AtlasTransfer(
                        current,
                        camera.pose(),
                        width,
                        height,
                        if (env.lowGpu || jank.degraded) min(32, budget.maxVisibleStars) else budget.maxVisibleStars,
                        sky,
                        toolbarHeight,
                        if (recordAperture) recordDetailFooterHeight else footerHeight,
                        recordShift,
                    )
                } else {
                    null
                }
                if (next == MemoryDisplayMode.ARCHIVE) {
                    firstGalaxy = focused
                    vm.showArchiveScope(focused)
                    interruptEventForCamera()
                    stopFlight()
                    pendingGalaxyEntryId = null
                    entryPose = null
                    returnStart = null
                    settleAt = null
                    outgoing = null
                    pendingAtomNavigation = null
                    selectedId = null
                    archivePose = camera.pose()
                } else {
                    safeNotice = false
                    vm.clearArchiveSelection()
                    // A mid-flight reversal goes back to the exact view which was still on screen.
                    if (transfer != null) {
                        focused = transfer.scene.focusedGalaxyId
                        camera.applyPose(transfer.camera.pose())
                    }
                }
                mode = next
            }

            val record = rememberGalaxyRecord(memoryId)
            // Freeze the same optical origin for an in-progress star or archive transfer.
            val sceneShiftY = specimen?.verticalShiftY ?: transfer?.verticalShiftY ?: recordShift
            var archiveSearching by remember { mutableStateOf(false) }
            val canPage = player && clearSky && focused != null && selected == null && !record.finding
            BackHandler(
                enabled = (player && !sky) || phenomenaSheetOpen || (searchOpen && sky) || transfer != null || selected != null ||
                    focused != null || archiveReaderId != null || archiveState.selectedAtomIds.isNotEmpty(),
            ) {
                when {
                    phenomenaSheetOpen -> phenomenaSheetOpen = false
                    searchOpen && sky -> closeSearch()
                    transfer != null -> changeMode(if (sky) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY)
                    archiveState.selectedAtomIds.isNotEmpty() -> vm.clearArchiveSelection()
                    editingId != null -> editingId = null
                    selected != null -> closeDetail()
                    sky && archiveReaderId != null -> returnToReader()
                    !sky && (player || focused != null) -> changeMode(MemoryDisplayMode.SKY)
                    else -> returnToOverview()
                }
            }

            val topInset = with(LocalDensity.current) { if (reviewVisible) 0.dp else toolbarHeight.toDp() }
            // Keep the star field behind the floating dock, but never put an action under it.
            val bottomInset = LocalSoftwareDockInset.current + with(LocalDensity.current) {
                WindowInsets.navigationBars.getBottom(this).toDp()
            }
            val dockEdge = with(LocalDensity.current) { bottomInset.roundToPx() }
            val controlsInset = Modifier.windowInsetsPadding(WindowInsets(bottom = bottomInset))
            val ground = when {
                governanceEntry != null -> archivePaper(palette).sheet
                selected != null -> archiveGround
                sky || transfer != null -> palette.base
                else -> archiveGround
            }
            Box(
                // This full-window route already receives system insets from
                // its edge-to-edge host. Recalculating consumed insets from
                // transient global placement inside NavDisplay's Lookahead
                // re-enters measure on pop-to-map (CI artifact 18254384781).
                // Use ordinary inset consumption below; preserve the top,
                // horizontal, navigation-bar and floating-dock clearances.
                modifier.fillMaxSize().background(ground)
                    .then(if (canPage) Modifier.recordSwipe(record, toolbarHeight.toFloat(), (height - recordDetailFooterHeight).coerceAtLeast(toolbarHeight).toFloat()) else Modifier)
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    )
                    .onSizeChanged {
                        width = it.width
                        height = it.height
                    },
            ) {
                val currentScene = transfer?.scene ?: scene
                fun openRecent() {
                    crossing = null
                    ambientEpoch += 1
                    phenomenaSheetOpen = true
                }
                if ((sky || transfer != null || selected != null) && currentScene != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .atlasLayer(transfer, paper = false, active = sky)
                            .then(if (sky) capture else Modifier)
                            .then(fallbackTransition)
                            // The optical centre moves; the sky raster and touch surface stay full-bleed.
                            .testTag("memory.galaxy.canvas")
                            .semantics {
                                this[SkyPhenomenonKind] = playing?.takeIf { it.id == activeEventId }?.kind.orEmpty()
                                this[SkyPhenomenonProgress] = eventProgressState.floatValue
                                this[SkyIdleMotionAllowed] = idleSkyInputAllowed
                            }
                            .universePointerInput(
                                camera = camera,
                                hitIndex = hitIndex,
                                phenomenaHitIndex = phenomenaHitIndex,
                                nebulaHitIndex = nebulaHitIndex,
                                focusedGalaxyId = focused,
                                enabled = !(player && record.lyrics) && selected == null && mode == MemoryDisplayMode.SKY &&
                                    currentScene.mode == sceneMode && env.active && overlappingStars.isEmpty() &&
                                    !phenomenaSheetOpen && previewGalaxyId == null && selectedNebulaFingerprint == null &&
                                    governanceEntry == null && managedGalaxyId == null && renameGalaxyId == null,
                                damped = env.atlasMotion && !jank.degraded && !searchOpen,
                                viewportMinPx = min(width, height).toFloat(),
                                onInstrument = { false },
                                opticalShift = Offset(sceneShiftX, sceneShiftY),
                                gestureTopPx = if (recordAperture) toolbarHeight.toFloat() else 0f,
                                gestureBottomPx = if (recordAperture) (height - recordDetailFooterHeight).coerceAtLeast(toolbarHeight).toFloat() else height.toFloat(),
                                onGalaxyHit = { index ->
                                    currentScene.galaxyIds.getOrNull(index)?.let { startGalaxyEntry(it) }
                                },
                                onGalaxyLongPress = { index ->
                                    currentScene.galaxyIds.getOrNull(index)?.let {
                                        if (player) onReviewGalaxy(it) else previewGalaxyId = it
                                        labelEpoch += 1
                                    }
                                },
                                onZoomEnterGalaxy = { index ->
                                    currentScene.galaxyIds.getOrNull(index)?.let { startGalaxyEntry(it) }
                                },
                                onStarPress = { index ->
                                    pressedStar.value = currentScene.starAtomIds.getOrNull(index)
                                },
                                onStarHit = { index ->
                                    if (focused != null) currentScene.starAtomIds.getOrNull(index)?.let(::startAtomEntry)
                                },
                                onStarOverlap = { indexes ->
                                    overlappingStars = indexes.mapNotNull { currentScene.starAtomIds.getOrNull(it) }
                                },
                                onPhenomenonHit = { eventId ->
                                    ambientEpoch += 1
                                    if (activeEventId == eventId) {
                                        interruptEventForCamera()
                                    }
                                    vm.markSeen(eventId)
                                    governanceEntry = GovernanceEntry(eventId = eventId)
                                },
                                onNebulaHit = { fingerprint ->
                                    ambientEpoch += 1
                                    selectedNebulaFingerprint = fingerprint
                                },
                                onGestureStart = {
                                    crossing = null
                                    outgoing = null
                                    if (searchOpen) closeSearch()
                                    ambientEpoch += 1
                                    interruptEventForCamera()
                                    stopFlight()
                                    motion.moving = true
                                    labels = emptyList()
                                },
                                onGestureEnd = {
                                    ambientEpoch += 1
                                    if (flightRuntime.job == null) {
                                        motion.moving = false
                                    }
                                    labelEpoch += 1
                                },
                            )
                            .universeRenderer(
                                scene = currentScene,
                                neighbours = currentNeighbours,
                                galaxyPassage = outgoing,
                                lightClock = starlightClock,
                                skyCamera = camera,
                                camera = specimen?.camera ?: transfer?.camera ?: camera,
                                carriedStar = specimen?.index ?: -1,
                                frameTopPx = if (recordAperture) toolbarHeight else 0,
                                frameBottomPx = if (recordAperture) recordDetailFooterHeight else dockEdge,
                                opticalShift = Offset(sceneShiftX, sceneShiftY),
                                recordAperture = recordAperture,
                                instrument = if (recordAperture && specimen == null && transfer == null && outgoing == null)
                                    { view, front ->
                                        val turn = record.drag ?: record.position
                                        if (turn < 1f) record.rig.draw(this, view, currentScene.focusedGalaxyId.orEmpty(),
                                            front, 1f - me.rerere.rikkahub.ui.pages.software.visual.smooth(turn), record.playing, env.lowGpu || jank.degraded,
                                            galaxyColor(currentScene.galaxyColorBuckets.firstOrNull()?.toInt() ?: 0, palette.toUniverseRenderPalette()))
                                    } else null,
                                hitIndex = hitIndex,
                                palette = palette.toUniverseRenderPalette(),
                                budget = budget,
                                selectedAtomId = {
                                    if (specimen == null) pressedStar.value ?: searchHighlightId ?: selectedId else null
                                },
                                moving = { motion.moving },
                                lowGpu = env.lowGpu || env.thermalSevere || jank.degraded,
                                phenomenaHitIndex = phenomenaHitIndex,
                                nebulaHitIndex = nebulaHitIndex,
                                activePhenomenon = playing?.takeIf { it.id == activeEventId },
                                eventProgress = { eventProgressState.floatValue },
                                staticPhenomena = eventPlan.staticMarkers,
                                phenomenonCandidates = snapshot.events,
                                onPhenomenaVisibility = { frame ->
                                    if (transfer == null && specimen == null && outgoing == null && sky) {
                                        phenomenonFrames.value = frame
                                    }
                                },
                                onPhenomenonPainted = { id, progress ->
                                    if (currentScene === scene && transfer == null && specimen == null && outgoing == null && sky) {
                                        playbackReceipt.painted(id, progress)
                                    }
                                },
                                nebulae = nebulaVisuals,
                                extinguishVisuals = { extinguishState.value },
                                shaders = env.shaders,
                                night = night,
                            ),
                    ) {
                        outgoing?.takeUnless { it.economical }?.let { layer ->
                            val oldScene = layer.previous
                            Box(
                                Modifier.fillMaxSize()
                                    .graphicsLayer {
                                        alpha = layer.opacity
                                    }
                                    .universeRenderer(
                                        scene = oldScene,
                                        neighbours = currentNeighbours,
                                        lowGpu = env.lowGpu || env.thermalSevere || jank.degraded,
                                        camera = layer.departure,
                                        galaxyPassage = layer,
                                        hitIndex = remember(oldScene) { HitIndex() },
                                        palette = palette.toUniverseRenderPalette(),
                                        budget = budget,
                                        frameTopPx = 0,
                                        frameBottomPx = dockEdge,
                                        opticalShift = Offset(sceneShiftX, sceneShiftY),
                                        night = night,
                                    ),
                            )
                        }
                        if (sky && selected == null && !searchOpen) {
                            UniverseSemanticsLayer(
                                restoreAtom = restoreStar,
                                highlightedAtomId = searchHighlightId,
                                onRestored = { restoreStar = null },
                                scene = currentScene,
                                camera = camera,
                                items =
                                remember(
                                    snapshot.version,
                                    currentScene,
                                    focused,
                                    previewGalaxyId,
                                ) {
                                    UniverseSemantics.items(
                                        snapshot = snapshot,
                                        scene = currentScene,
                                        focusedGalaxyId = focused,
                                        selectedGalaxyId = previewGalaxyId,
                                    )
                                },
                                onActivate = { item ->
                                    crossing = null
                                    ambientEpoch += 1
                                    when (item.kind) {
                                        UniverseSemanticKind.GALAXY -> startGalaxyEntry(item.id)
                                        UniverseSemanticKind.ATOM -> if (focused != null) startAtomEntry(item.id)
                                    }
                                },
                                modifier = Modifier.align(Alignment.TopStart).offset {
                                    IntOffset(sceneShiftX.roundToInt(), sceneShiftY.roundToInt())
                                },
                            )
                        }
                        if (selected == null && sky && !searchOpen) {
                            if (focused == null) {
                                GalaxyLabels(
                                    scene = currentScene,
                                    labels = labels,
                                    camera = camera,
                                    fontScale = env.fontScale,
                                )
                            }
                            if (!player && currentScene.mode == UniverseSceneMode.FOCUSED) ObservationReadout(
                                currentScene, eventPlan.recent.size, jank.message, ::openRecent,
                                Modifier.align(Alignment.BottomCenter)
                                    .onSizeChanged { footerHeight = it.height }
                                    .then(controlsInset),
                            )
                        }
                    }
                }

                if ((!sky || transfer != null) && selected == null && archiveState.scopeGalaxyId == focused) {
                    InfosetVisualTheme(night = archiveNight, env = env, fonts = Infoset.fonts) {
                        CompositionLocalProvider(LocalAtlasTransfer provides transfer) {
                            Box(
                                Modifier.fillMaxSize()
                                    .atlasLayer(transfer, paper = true, active = !sky)
                                    .then(if (sky) Modifier else capture)
                                    .then(fallbackTransition)
                                    .background(archivePaper(Infoset.palette).sheet)
                                    .imePadding(),
                            ) {
                                ArchiveScreen(
                                    state = archiveState,
                                    hostedToolbar = true,
                                    compactIndex = player && !archiveSearching,
                                    dockClearance = bottomInset,
                                    toolbarInset = topInset,
                                    firstGalaxyId = firstGalaxy,
                                    listState = archiveList,
                                    openChapters = openChapters,
                                    restoreRow = archiveOrigin,
                                    onReviewVisible = { reviewVisible = it },
                                    onSearchQueryChange = vm::updateArchiveSearchQuery,
                                    onFilterChange = {
                                        vm.updateArchiveFilter(it)
                                    },
                                    onSelectAtom = { row ->
                                        vm.setArchiveGalaxyGroupContext(row.groupGalaxyId)
                                        archiveOrigin = AtlasAddress(row.atom.id, row.groupGalaxyId, row.anchorInGroup)
                                        archiveReaderId = row.atom.id
                                        selectedId = row.atom.id
                                    },
                                    onToggleSelection = { row ->
                                        if (archiveState.selectedAtomIds.isEmpty()) {
                                            vm.setArchiveGalaxyGroupContext(row.groupGalaxyId)
                                        }
                                        vm.toggleArchiveSelection(row.atom.id)
                                    },
                                    onSelectAllVisible = vm::replaceArchiveSelection,
                                    onClearSelection = vm::clearArchiveSelection,
                                    onAssignSelection = { galaxyId ->
                                        val ids = archiveState.selectedAtomIds.toList()
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.assign(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                    galaxyId = galaxyId,
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "加入 Galaxy 失败"
                                            }
                                        }
                                    },
                                    onUnassignSelection = {
                                        val ids = archiveState.selectedAtomIds.toList()
                                        val groupGalaxyId = archiveState.currentGalaxyGroupContext
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.unassign(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                    galaxyId = requireNotNull(groupGalaxyId),
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "移出 Galaxy 失败"
                                            }
                                        }
                                    },
                                    onSetPrimarySelection = { galaxyId ->
                                        val ids = archiveState.selectedAtomIds.toList()
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.setPrimary(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                    galaxyId = galaxyId,
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "设置主归属失败"
                                            }
                                        }
                                    },
                                    onCreateGalaxyFromSelection = { name, description, reason ->
                                        val ids = archiveState.selectedAtomIds.toList()
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.createGalaxy(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                    name = name,
                                                    description = description,
                                                    reason = reason,
                                                )
                                            }.onSuccess {
                                                vm.clearArchiveSelection()
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "建立 Galaxy 失败"
                                            }
                                        }
                                    },
                                    onPinSelection = {
                                        val ids = archiveState.selectedAtomIds.toList()
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.pin(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                )
                                            }.onSuccess {
                                                vm.clearArchiveSelection()
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "批量置顶失败"
                                            }
                                        }
                                    },
                                    onDeleteSelection = {
                                        val ids = archiveState.selectedAtomIds.toList()
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.delete(
                                                    memoryId = memoryId,
                                                    atomIds = ids,
                                                )
                                            }.onSuccess {
                                                vm.clearArchiveSelection()
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "批量删除失败"
                                            }
                                        }
                                    },
                                    onRestoreArchivedGalaxy = { galaxy ->
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                archiveActions.restoreGalaxy(
                                                    memoryId = memoryId,
                                                    galaxyId = galaxy.id,
                                                    expectedRevision = galaxy.revision,
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "恢复 Galaxy 失败"
                                            }
                                        }
                                    },
                                    onReviewKeep = { galaxy ->
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                galaxyService.reviewKeep(
                                                    library = memoryId,
                                                    actor = me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                                                    galaxyId = galaxy.id,
                                                    expectedRevision = galaxy.revision,
                                                    reason = "memory_universe_review_keep",
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "保留待整理星系 失败"
                                            }
                                        }
                                    },
                                    onReviewMerge = { source, target ->
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                galaxyService.merge(
                                                    library = memoryId,
                                                    actor = me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                                                    sourceIds = listOf(source.id),
                                                    targetId = target.id,
                                                    reason = "memory_universe_review_merge",
                                                    expectedRevisions =
                                                    mapOf(
                                                        source.id to source.revision,
                                                        target.id to target.revision,
                                                    ),
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "合并待整理星系 失败"
                                            }
                                        }
                                    },
                                    onReviewArchive = { galaxy ->
                                        scope.launch {
                                            archiveActionError = null
                                            runCatching {
                                                galaxyService.archive(
                                                    library = memoryId,
                                                    actor = me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                                                    galaxyId = galaxy.id,
                                                    expectedRevision = galaxy.revision,
                                                    reason = "memory_universe_review_archive",
                                                )
                                            }.onFailure { failure ->
                                                archiveActionError =
                                                    failure.message?.takeIf(String::isNotBlank)
                                                        ?: "归档待整理星系 失败"
                                            }
                                        }
                                    },
                                    actionError = archiveActionError,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }

                selected?.let { atom ->
                    InfosetVisualTheme(night = archiveNight, env = env, fonts = Infoset.fonts) {
                        key(atom.id, sourceActor, playerActor, memoryId) {
                            val owner = sourceActor ?: playerActor
                            val evidence = if (owner != null) {
                                val flow = remember(memoryId, atom.id, atom.updatedAt, owner, settings.assistants) {
                                    sourceDatabase.invalidationTracker.createFlow(
                                        "memory_atom", "object_reference_edge", "message_node", "conversationentity", "memory_file"
                                    ).mapLatest {
                                        readAtomSourcePreviews(memoryId, atom.id, owner, settingsStore, sourceAtoms, sourceChats, sourceFiles)
                                    }
                                }
                                flow.collectAsStateWithLifecycle(initialValue = emptyList()).value
                            } else null
                            AtomDetailScreen(
                                memoryId = memoryId,
                                atom = atom,
                                resolvedSources = evidence,
                                snapshot = snapshot,
                                focusedGalaxyId = selectedCoreContext.galaxyId,
                                coreResult = selectedCoreContext.result,
                                onBack = ::closeDetail,
                                flight = specimen,
                                fromArchive = !sky,
                                allowLocate = !reviewEntry,
                                scroll = if (!sky) archiveReader else androidx.compose.foundation.rememberScrollState(),
                                onEdit = { editingId = atom.id },
                                onDelete = {
                                    scope.launch {
                                        try {
                                        when (
                                            atomEditService.delete(
                                                memoryId = memoryId,
                                                atomId = atom.id,
                                                expectedUpdatedAt = atom.updatedAt,
                                                owner = owner?.toString(),
                                            )
                                        ) {
                                            is MemoryAtomEditResult.Success -> {
                                                if (!sky) archiveReaderId = null
                                                selectedId = null
                                                editingId = null
                                                if (initialAtomId != null) onCloseInitialAtom?.invoke()
                                            }
                                            is MemoryAtomEditResult.Conflict -> android.widget.Toast.makeText(
                                                context, "记忆已变化，请重新打开", android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (_: Exception) { android.widget.Toast.makeText(context,
                                            "未删除，来源或权限无法确认", android.widget.Toast.LENGTH_SHORT).show() }
                                    }
                                },
                                onLocateInGalaxy = {
                                    record.reveal(false)
                                    ambientEpoch += 1
                                    val target =
                                        UniverseSearch.locateAtom(
                                            snapshot = snapshot,
                                            atomId = atom.id,
                                            focusedGalaxyId = focused,
                                        )
                                    selectedId = null
                                    mode = MemoryDisplayMode.SKY
                                    safeNotice = false
                                    pendingAtomNavigation =
                                        PendingAtomNavigation(
                                            atomId = atom.id,
                                            galaxyId = target.galaxyId,
                                        )
                                    when {
                                        target.galaxyId == focused -> Unit
                                        target.galaxyId != null -> startGalaxyEntry(target.galaxyId)
                                        focused != null -> returnToOverview()
                                    }
                                },
                                onOpenMarkdownSource = onOpenMarkdownSource,
                                onOpenChatSource = onOpenChatSource,
                                onOpenInspectorForAtom = { atomId ->
                                    governanceEntry = GovernanceEntry(atomId = atomId)
                                },
                                modifier = Modifier.fillMaxSize().cataloguePaper(Infoset.palette).then(controlsInset),
                            )
                            specimen?.let { current ->
                                SpecimenOverlay(current) {
                                    if (passage === current && selectedId == current.atomId) finishReading()
                                }
                            }
                        }
                    }
                }

                editingId?.let { id ->
                    snapshot.atoms.firstOrNull { it.id == id }?.let { atom ->
                        InfosetVisualTheme(night = archiveNight, env = env, fonts = Infoset.fonts) {
                            AtomEditScreen(
                                atom = atom,
                                onBack = { editingId = null },
                                onSaved = {
                                    editingId = null
                                    selectedId = it.id
                                },
                                modifier = Modifier.fillMaxSize().cataloguePaper(Infoset.palette).then(controlsInset),
                                service = atomEditService,
                            )
                        }
                    }
                }

                if (selected == null && !reviewVisible && governanceEntry == null && managedGalaxyId == null) {
                    transfer?.let { current ->
                        AtlasTransferOverlay(current, toPaper = !sky) {
                            if (crossing === current) crossing = null
                        }
                    }
                    InfosetVisualTheme(night = sky || archiveNight, env = env, fonts = Infoset.fonts) {
                        val surface = Infoset.palette
                        val shading = if (sky) {
                            Modifier
                        } else {
                            Modifier.background(
                                Brush.verticalGradient(
                                    listOf(archiveGround, archiveGround.copy(alpha = .88f), Color.Transparent)
                                )
                            )
                        }
                        // Both toolbar branches must observe one lens, independent of ink transfer time.
                        val lens = rememberLensTravel(if (sky) 1 else 0, !env.atlasMotion)
                        CompositionLocalProvider(
                            LocalAtlasLens provides lens,
                            LocalDarkMode provides (sky || archiveNight),
                            LocalAtlasTransfer provides transfer,
                            LocalAtlasBackdrop provides tabBackdrop,
                        ) {
                            Column(
                                Modifier.align(Alignment.TopCenter).fillMaxWidth()
                                    .onSizeChanged { toolbarHeight = it.height }
                                    .then(shading),
                            ) {
                                if (!sky) {
                                    ArchiveToolbar(
                                        recordMode = player,
                                        onRecent = if (eventPlan.recent.isEmpty()) null else ::openRecent,
                                        onSearchState = { archiveSearching = it },
                                        query = archiveState.searchQuery,
                                        change = { query ->
                                            vm.updateArchiveSearchQuery(query)
                                            scope.launch { archiveList.scrollToItem(0) }
                                        },
                                        count = archiveState.visibleAtomIds.size,
                                        axisRoot = axisRoot,
                                        review = reviewEntry,
                                        onSky = { changeMode(MemoryDisplayMode.SKY) },
                                        chrome = overviewChrome,
                                    )
                                } else if (player && !searchOpen) {
                                    androidx.compose.foundation.layout.Spacer(Modifier.size(56.dp))
                                } else {
                                    SearchHeader(searchOpen, !env.atlasMotion) { open ->
                                        if (open) {
                                            SearchCapsule(
                                                searchQuery,
                                                {
                                                    searchResults = emptyList()
                                                    searchQuery = it
                                                },
                                                "搜索记忆之宇",
                                                ::closeSearch,
                                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                active = searchOpen,
                                                field = Modifier.testTag("memory.universe.search.input"),
                                                closeLabel = "关闭",
                                            )
                                        } else {
                                            LaunchedEffect(searchOpen, restoreSearchFocus) {
                                                if (!searchOpen && restoreSearchFocus) {
                                                    restoreSearchFocus = false
                                                    searchButton.requestFocus()
                                                }
                                            }
                                            UniverseToolbar(
                                                mode = mode,
                                                changeMode = ::changeMode,
                                                focused = focused != null,
                                                locating = archiveReaderId != null,
                                                name = snapshot.activeGalaxies.firstOrNull { it.id == focused }?.name,
                                                onOverview = {
                                                    crossing = null
                                                    when {
                                                        searchOpen -> closeSearch()
                                                        archiveReaderId != null -> returnToReader()
                                                        else -> returnToOverview()
                                                    }
                                                },
                                                onInfo = {
                                                    crossing = null
                                                    if (searchOpen) closeSearch()
                                                    previewGalaxyId = focused
                                                },
                                                onSearch = {
                                                    crossing = null
                                                    ambientEpoch += 1
                                                    if (searchOpen) closeSearch() else searchOpen = true
                                                },
                                                searchButton = searchButton,
                                                chrome = overviewChrome,
                                            )
                                        }
                                    }
                                }
                                if (safeNotice && !sky && !reviewEntry) {
                                    Column(
                                        Modifier.fillMaxWidth().testTag("memory.sky.safe.notice")
                                            .padding(horizontal = 18.dp, vertical = 4.dp),
                                    ) {
                                        IText(SAFE_FALLBACK_MESSAGE, Infoset.type.bodySmall, color = surface.ink)
                                        QuietAction(
                                            "重试星图",
                                            onClick = {
                                                health.clearForRetry()
                                                changeMode(MemoryDisplayMode.SKY)
                                            },
                                            modifier = Modifier.testTag("memory.sky.safe.retry").heightIn(min = 48.dp),
                                        )
                                    }
                                }
                            }
                            if (player && !searchOpen) {
                                GalaxyRecordSurface(
                                    record = record, snapshot = snapshot, actor = requireNotNull(playerActor),
                                    focused = focused, sky = sky, axisRoot = axisRoot,
                                    archiveProgress = transfer?.progress?.value ?: (1f - quickMode.value),
                                    searching = !sky && (archiveSearching || archiveState.searchQuery.isNotEmpty()),
                                    bottom = bottomInset, chrome = overviewChrome, searchButton = searchButton,
                                    onSearch = { crossing = null; ambientEpoch += 1; searchOpen = true },
                                    onGalaxy = { if (focused != it) startGalaxyEntry(it) },
                                    onOverview = { crossing = null; returnToOverview() },
                                    onMode = { changeMode(if (sky) MemoryDisplayMode.ARCHIVE else MemoryDisplayMode.SKY) },
                                    onStar = { if (record.lyrics) selectedId = it else startAtomEntry(it) },
                                    onInfo = { previewGalaxyId = it },
                                    onRename = { renameGalaxyId = it },
                                    onManage = onReviewGalaxy, onReview = onReviewGalaxy,
                                    footer = { footerHeight = it },
                                    detailFooter = { recordDetailFooterHeight = it },
                                    camera = camera, opticalShiftY = sceneShiftY,
                                    opticalTopPx = toolbarHeight,
                                    overviewExtras = {},
                                    interact = !phenomenaSheetOpen && previewGalaxyId == null &&
                                        renameGalaxyId == null && selectedNebulaFingerprint == null,
                                )
                            }
                        }
                    }
                    if (searchOpen && sky) {
                        UniverseSearchOverlay(
                            query = searchQuery,
                            results = searchResults.filter { result ->
                                result.kind == UniverseSearchKind.GALAXY ||
                                    focused?.let { id -> snapshot.activeMembershipsByAtom[result.id].orEmpty().any { it.galaxyId == id } } == true
                            },
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset).then(controlsInset),
                            onSelect = { result ->
                                ambientEpoch += 1
                                closeSearch()
                                when (result.kind) {
                                    UniverseSearchKind.GALAXY -> startGalaxyEntry(result.id)
                                    UniverseSearchKind.ATOM -> {
                                        val target =
                                            UniverseSearch.locateAtom(
                                                snapshot = snapshot,
                                                atomId = result.id,
                                                focusedGalaxyId = focused,
                                            )
                                        pendingAtomNavigation =
                                            PendingAtomNavigation(
                                                atomId = result.id,
                                                galaxyId = target.galaxyId,
                                            )
                                        when {
                                            target.galaxyId == focused -> Unit
                                            target.galaxyId != null -> startGalaxyEntry(target.galaxyId)
                                            focused != null -> returnToOverview()
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                if (overlappingStars.isNotEmpty()) {
                    val candidates = snapshot.atoms.filter { it.id in overlappingStars }
                    FolioDialog(
                        onDismissRequest = { overlappingStars = emptyList() },
                        title = { IText("这里有 " + candidates.size + " 颗记忆", type.title) },
                        text = {
                            candidates.forEach { atom ->
                                QuietAction(atomDetailTitle(atom), {
                                    overlappingStars = emptyList()
                                    startAtomEntry(atom.id)
                                }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("memory.overlap/" + atom.id))
                            }
                        },
                        confirmButton = { QuietAction("返回星图", { overlappingStars = emptyList() }) },
                    )
                }
                if (phenomenaSheetOpen) {
                    RecentPhenomenaSheet(
                        items = recentPhenomena,
                        onDismiss = { phenomenaSheetOpen = false },
                        onOpen = { item ->
                            phenomenaSheetOpen = false
                            vm.markSeen(item.eventId)
                            governanceEntry = GovernanceEntry(eventId = item.eventId)
                        },
                    )
                }

                selectedNebula?.let { nebula ->
                    NebulaInfoSheet(
                        nebula = nebula,
                        onDismiss = { selectedNebulaFingerprint = null },
                        onEstablishGalaxy =
                        if (nebula.proposalId != null) {
                            {
                                selectedNebulaFingerprint = null
                                governanceEntry = GovernanceEntry(openProposals = true)
                            }
                        } else {
                            null
                        },
                    )
                }
                previewGalaxy?.let { galaxy ->
                    GalaxyCardSheet(
                        galaxy = galaxy,
                        snapshot = snapshot,
                        onDismiss = { previewGalaxyId = null },
                        onViewAllChanges = {
                            previewGalaxyId = null
                            governanceEntry = GovernanceEntry(galaxyId = galaxy.id)
                        },
                        onManage = {
                            previewGalaxyId = null
                            managedGalaxyId = galaxy.id
                        },
                        onOpenPendingProposals = {
                            previewGalaxyId = null
                            governanceEntry =
                                GovernanceEntry(
                                    galaxyId = galaxy.id,
                                    openProposals = true,
                                )
                        },
                    )
                }

                LaunchedEffect(renameGalaxyId, snapshot.version) {
                    if (renameGalaxyId != null && snapshot.activeGalaxies.none { it.id == renameGalaxyId }) {
                        renameGalaxyId = null
                    }
                }
                snapshot.activeGalaxies.firstOrNull { it.id == renameGalaxyId }?.let { galaxy ->
                    GalaxyRenameDialog(galaxy, snapshot, galaxyService) { renameGalaxyId = null }
                }

                managedGalaxyId?.let { galaxyId ->
                    GalaxyManageSheet(
                        memoryId = memoryId,
                        galaxyId = galaxyId,
                        snapshot = snapshot,
                        service = galaxyService,
                        onDismiss = { managedGalaxyId = null },
                        onOpenInspector = { id ->
                            managedGalaxyId = null
                            governanceEntry = GovernanceEntry(galaxyId = id)
                        },
                    )
                }

                governanceEntry?.let { entry ->
                    Box(Modifier.fillMaxSize().cataloguePaper(palette).then(controlsInset)) {
                        GovernanceOverlayHost(
                            memoryId = memoryId,
                            snapshot = snapshot,
                            entry = entry,
                            service = galaxyService,
                            onDismiss = { governanceEntry = null },
                            onOpenAtom = { atomId ->
                                governanceEntry = null
                                if (!sky) archiveReaderId = atomId
                                selectedId = atomId
                            },
                            onOpenChatSource = onOpenChatSource,
                            onOpenReview = {
                                governanceEntry = null
                                vm.updateArchiveSearchQuery("")
                                vm.updateArchiveFilter(ArchiveFilter.REVIEW_GALAXIES)
                                changeMode(MemoryDisplayMode.ARCHIVE)
                                scope.launch { archiveList.scrollToItem(0) }
                            },
                            onManualRestoreRequested = { changeId ->
                                scope.launch {
                                    val change = galaxyService.change(memoryId, changeId)
                                    val item =
                                        change?.let {
                                            ChangeInspectorReadModel(galaxyService).toItem(it)
                                        }
                                    val galaxyId =
                                        (item?.afterGalaxies.orEmpty() + item?.beforeGalaxies.orEmpty())
                                            .firstOrNull()
                                            ?.id
                                    if (galaxyId != null) {
                                        governanceEntry = null
                                        managedGalaxyId = galaxyId
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val SKY_SETTLE_MS = 900

private class MotionState {
    var moving by mutableStateOf(false)
}

internal fun measureGalaxyLabels(
    current: Scene,
    width: Int,
    measurer: TextMeasurer,
    labelStyle: TextStyle,
): List<IntSize> {
    val maxWidth = (width * .42f).roundToInt().coerceAtLeast(1)
    return current.galaxyNames.map { name ->
        val title = measurer.measure(
            name,
            labelStyle,
            maxLines = 1,
            constraints = Constraints(maxWidth = maxWidth),
        ).size
        IntSize(title.width + 2, title.height + 2)
    }
}

internal fun layoutLabels(
    scene: Scene,
    camera: CameraPose,
    width: Float,
    height: Float,
    density: Float,
    metrics: List<IntSize>,
    top: Int,
    bottom: Int,
    selectedGalaxyId: String?,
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
        galaxiesOnly = true,
    )
    val blocked = ArrayList<LabelRect>(scene.galaxyIds.size)
    scene.galaxyIds.indices.forEach { index ->
        if (projection.galaxyVisible[index].toInt() == 0) return@forEach
        val r = max(14f * density, projection.galaxyHitRadius[index] * .88f)
        blocked +=
            LabelRect(
                projection.galaxyX[index] - r,
                projection.galaxyY[index] - r,
                projection.galaxyX[index] + r,
                projection.galaxyY[index] + r,
            )
    }
    val maxExtent = scene.galaxyExtent.maxOrNull() ?: 0f
    val largeThreshold = maxExtent * .72f
    val candidates =
        scene.galaxyIds.indices.mapNotNull { index ->
            if (projection.galaxyX[index] !in 0f..width ||
                projection.galaxyY[index] !in top.toFloat()..(height - bottom)
            ) {
                return@mapNotNull null
            }
            val flags = scene.galaxyFlags[index]
            val priority =
                when {
                    scene.galaxyIds[index] == selectedGalaxyId -> 5_000_000
                    flags and GalaxySceneFlags.NEAR_FIELD != 0 -> 4_000_000
                    scene.galaxyExtent[index] >= largeThreshold ->
                        3_000_000 + (scene.galaxyExtent[index] * 10_000f).toInt()
                    scene.galaxyUnreadEventCounts[index] > 0 ->
                        2_000_000 + scene.galaxyUnreadEventCounts[index]
                    else -> 1_000_000 - index
                }
            LabelCandidate(
                id = scene.galaxyIds[index],
                anchorX = projection.galaxyX[index],
                anchorY = projection.galaxyY[index],
                width = metrics[index].width.toFloat(),
                height = metrics[index].height.toFloat(),
                priority = priority,
            )
        }
    return LabelLayout.layout(
        candidates = candidates,
        bounds =
        LabelRect(
            16f * density,
            top + 12f * density,
            width - 16f * density,
            height - bottom - 12f * density,
        ),
        blocked = blocked,
        gap = ATLAS_LABEL_GAP_DP * density,
        maxLeaderDistance = 72f * density,
    )
}

@Composable
internal fun GalaxyLabels(
    scene: Scene,
    labels: List<PositionedLabel>,
    camera: UniverseCamera,
    fontScale: Float,
) {
    val palette = Infoset.palette
    val type = Infoset.type
    if (labels.isEmpty()) return
    val presentation = overviewLabelPresentation(fontScale)
    val density = LocalDensity.current
    val animate = Infoset.env.atlasMotion
    // Idle layout has one reveal for the entire layer. Offset updates do not restart it.
    val reveal = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(animate) {
        if (animate) {
            reveal.animateTo(1f, tween(InfosetMotion.SHORT, easing = InfosetMotion.Out))
        } else {
            reveal.snapTo(1f)
        }
    }
    labels.forEach { label ->
        val index = scene.galaxyIds.indexOf(label.id)
        if (index < 0) return@forEach
        val scratch = remember { ProjectionScratch() }
        val rect = label.rect
        val width = with(density) { (rect.right - rect.left).toDp() }
        val height = with(density) { (rect.bottom - rect.top).toDp() }
        // Only placement observes the camera. Idle rotation keeps the leader attached without
        // remeasuring text, restarting the collision pass or recomposing the surrounding screen.
        Column(
            Modifier
                .offset {
                    UniverseProjection.projectPoint(
                        scene.galaxyWorldX[index] - camera.targetX,
                        scene.galaxyWorldY[index] - camera.targetY,
                        scene.galaxyWorldZ[index] - camera.targetZ,
                        scene.viewport.widthPx, scene.viewport.heightPx,
                        camera.yaw, camera.pitch, camera.zoom, scratch, scene.galaxyDepthBias[index],
                    )
                    IntOffset(
                        (rect.left + scratch.x - label.anchorX).roundToInt(),
                        (rect.top + scratch.y - label.anchorY).roundToInt(),
                    )
                }
                .width(width).height(height)
                .graphicsLayer {
                    // The leader extends beyond the text bounds. Do not crop it in a fade layer.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = reveal.value
                    translationY = (1f - reveal.value) * 5.dp.toPx()
                }
                .clearAndSetSemantics {}
                .drawBehind {
                    if (presentation.showLeaderLines) {
                        val x = label.anchorX - rect.left
                        val y = label.anchorY - rect.top
                        val end = Offset(x.coerceIn(0f, size.width), y.coerceIn(0f, size.height))
                        val start = Offset(x, y)
                        val delta = end - start
                        val trim = min(.65f, 7.dp.toPx() / delta.getDistance().coerceAtLeast(1f))
                        drawLine(palette.line2.copy(alpha = .49f), start + delta * trim, end, .75.dp.toPx())
                        drawCircle(palette.accent, 1.1.dp.toPx(), end)
                    }
                },
            verticalArrangement = Arrangement.Center,
        ) {
            IText(
                scene.galaxyNames[index],
                type.label.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = palette.ink,
                maxLines = 1,
            )
        }
    }
}

private data class PendingAtomNavigation(
    val atomId: String,
    val galaxyId: String?,
)

private class FlightRuntime {
    var token: Long = 0L
    var job: Job? = null
    var highlightJob: Job? = null
}
