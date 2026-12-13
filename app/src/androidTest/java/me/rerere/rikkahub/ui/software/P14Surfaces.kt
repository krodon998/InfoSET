package me.rerere.rikkahub.ui.software

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.ArchiveControls
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.buildArchiveUiState
import me.rerere.rikkahub.ui.pages.software.MemoryDisplayMode
import me.rerere.rikkahub.ui.pages.software.universe.ArchiveScreen
import me.rerere.rikkahub.ui.pages.software.universe.AtomDetailScreen
import me.rerere.rikkahub.ui.pages.software.universe.GalaxyLabels
import me.rerere.rikkahub.ui.pages.software.universe.HitIndex
import me.rerere.rikkahub.ui.pages.software.universe.NebulaHitIndex
import me.rerere.rikkahub.ui.pages.software.universe.NebulaVisual
import me.rerere.rikkahub.ui.pages.software.universe.ObservationReadout
import me.rerere.rikkahub.ui.pages.software.universe.RenderBudgetPolicy
import me.rerere.rikkahub.ui.pages.software.universe.Scene
import me.rerere.rikkahub.ui.pages.software.universe.SpecimenFlight
import me.rerere.rikkahub.ui.pages.software.universe.UniverseCamera
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemantics
import me.rerere.rikkahub.ui.pages.software.universe.UniverseSemanticsLayer
import me.rerere.rikkahub.ui.pages.software.universe.UniverseToolbar
import me.rerere.rikkahub.ui.pages.software.universe.layoutLabels
import me.rerere.rikkahub.ui.pages.software.universe.measureGalaxyLabels
import me.rerere.rikkahub.ui.pages.software.universe.overviewLabelPresentation
import me.rerere.rikkahub.ui.pages.software.universe.toUniverseRenderPalette
import me.rerere.rikkahub.ui.pages.software.universe.universeRenderer
import me.rerere.rikkahub.ui.pages.software.visual.Infoset

/** Composes the production renderer, label collision pass and controls in a fixed viewport. */
@Composable
internal fun P14Field(
    model: UniverseSnapshot,
    scene: Scene,
    camera: UniverseCamera,
    modifier: Modifier = Modifier,
    selected: String? = null,
    carried: Int = -1,
    tools: Boolean = true,
    toolbar: Boolean = true,
    nebulae: List<NebulaVisual> = emptyList(),
    clouds: NebulaHitIndex? = null,
    onRecent: () -> Unit = {},
    onSelect: (String) -> Unit = {},
) {
    val env = Infoset.env
    val style = Infoset.type
    val density = LocalDensity.current
    val focused = scene.focusedGalaxyId
    val top = with(density) { (if (focused != null) 110.dp else 60.dp).roundToPx() }
    val bottom = with(density) { 72.dp.roundToPx() }
    val budget = remember(model, focused, env.lowGpu) {
        RenderBudgetPolicy.forScene(model.atoms.size, focused != null, env.lowGpu, false, false)
    }
    val measurer = rememberTextMeasurer()
    val labels = remember(scene, camera.pose(), env.fontScale, tools) {
        if (focused != null || !tools) {
            emptyList()
        } else {
            val viewport = scene.viewport
            val sizes = measureGalaxyLabels(
                scene,
                viewport.widthPx.toInt(),
                overviewLabelPresentation(env.fontScale).showMeta,
                measurer,
                style.label.copy(fontSize = 12.sp, lineHeight = 16.sp),
                style.mono.copy(fontSize = 10.sp, lineHeight = 14.sp),
            )
            layoutLabels(scene, camera.pose(), viewport.widthPx, viewport.heightPx, density.density, sizes, top, bottom, null)
        }
    }
    Box(
        modifier.fillMaxSize().testTag("p14.field").universeRenderer(
            scene, camera, remember { HitIndex() }, Infoset.palette.toUniverseRenderPalette(), budget,
            selectedAtomId = { selected }, carriedStar = carried, lowGpu = env.lowGpu,
            nebulae = nebulae, nebulaHitIndex = clouds, shaders = env.shaders, night = Infoset.palette.night,
            staticPhenomena = model.events, frameTopPx = top, frameBottomPx = bottom,
        ),
    ) {
        if (tools) {
            GalaxyLabels(scene, labels, camera, env.fontScale)
            UniverseSemanticsLayer(
                items = remember(model, scene) { UniverseSemantics.items(model, scene, focused) },
                onActivate = { onSelect(it.id) },
                scene = scene,
                camera = camera,
            )
            if (toolbar) {
                UniverseToolbar(
                    MemoryDisplayMode.SKY, {}, focused != null, scene.galaxyNames.firstOrNull(),
                    {}, {}, {}, remember { FocusRequester() }, chrome = {},
                )
            }
            ObservationReadout(
                scene, if (focused == null) scene.galaxyIds.size - labels.size else 0, model.driftingAtoms.size,
                model.reviewGalaxies.size, model.events.size, null, {}, onRecent, Modifier.align(
                    Alignment.BottomCenter
                ),
            )
        }
    }
}

@Composable
internal fun P14Archive(
    model: UniverseSnapshot,
    initial: ArchiveControls = ArchiveControls(),
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit = {},
) {
    var controls by remember(initial) { mutableStateOf(initial) }
    ArchiveScreen(
        state = remember(controls, model) { buildArchiveUiState(model, controls, P14Fixture.NOW) },
        onSearchQueryChange = { controls = controls.copy(searchQuery = it) },
        onFilterChange = { controls = controls.copy(currentFilter = it) },
        onSelectAtom = { onSelect(it.atom.id) },
        onToggleSelection = {
            val ids = controls.selectedAtomIds
            controls = controls.copy(selectedAtomIds = if (it.atom.id in ids) ids - it.atom.id else ids + it.atom.id)
        },
        onSelectAllVisible = {}, onClearSelection = { controls = controls.copy(selectedAtomIds = emptySet()) },
        onAssignSelection = {
        }, onUnassignSelection = {}, onSetPrimarySelection = {}, onCreateGalaxyFromSelection = { _, _, _ -> },
        onPinSelection = {
        }, onDeleteSelection = {}, onRestoreArchivedGalaxy = {}, actionError = null, modifier = modifier,
    )
}

@Composable
internal fun P14Detail(model: UniverseSnapshot, atom: MemoryAtom, flight: SpecimenFlight? = null) {
    AtomDetailScreen(
        memoryId = atom.memoryId, atom = atom, snapshot = model, focusedGalaxyId = model.anchorByAtom[atom.id],
        coreResult = null, onBack = {}, onEdit = {}, onDelete = {}, onLocateInGalaxy = {},
        onOpenMarkdownSource = { _, _ -> }, onOpenChatSource = { _, _ -> }, flight = flight,
        fromArchive = flight == null,
    )
}
