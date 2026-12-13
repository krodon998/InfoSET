package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.software.visual.focusRing
import kotlin.math.roundToInt

enum class UniverseSemanticKind {
    GALAXY,
    ATOM,
}

data class UniverseSemanticItem(
    val kind: UniverseSemanticKind,
    val id: String,
    val description: String,
    val priority: Long,
)

object UniverseSemantics {
    const val MAX_ITEMS = 50

    fun items(
        snapshot: UniverseSnapshot,
        scene: Scene,
        focusedGalaxyId: String?,
        selectedGalaxyId: String? = null,
    ): List<UniverseSemanticItem> {
        val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
        return if (focusedGalaxyId == null) {
            overviewItems(snapshot, scene, selectedGalaxyId, atomById)
        } else {
            focusedItems(snapshot, scene, focusedGalaxyId, atomById)
        }
    }

    private fun overviewItems(
        snapshot: UniverseSnapshot,
        scene: Scene,
        selectedGalaxyId: String?,
        atomById: Map<String, MemoryAtom>,
    ): List<UniverseSemanticItem> {
        val result = ArrayList<UniverseSemanticItem>(MAX_ITEMS)
        scene.galaxyIds.indices
            .map { index ->
                val flags = scene.galaxyFlags.getOrElse(index) { 0 }
                val priority =
                    when {
                        scene.galaxyIds[index] == selectedGalaxyId -> 5_000_000_000L
                        flags and GalaxySceneFlags.CURRENT_FOCUS != 0 -> 4_500_000_000L
                        flags and GalaxySceneFlags.NEAR_FIELD != 0 -> 4_000_000_000L
                        else -> 3_000_000_000L
                    } +
                        scene.galaxyMemberCounts.getOrElse(index) { 0 }.toLong() * 10_000L -
                        index
                UniverseSemanticItem(
                    kind = UniverseSemanticKind.GALAXY,
                    id = scene.galaxyIds[index],
                    description =
                    "星系 ${scene.galaxyNames[index]}，" +
                        "${scene.galaxyMemberCounts.getOrElse(index) { 0 }} 条记忆",
                    priority = priority,
                )
            }
            .sortedWith(
                compareByDescending<UniverseSemanticItem> { it.priority }
                    .thenBy { it.id },
            )
            .forEach { item ->
                if (result.size < MAX_ITEMS) result += item
            }

        if (result.size >= MAX_ITEMS) return result

        scene.starAtomIds.indices
            .asSequence()
            .filter { index ->
                scene.starFlags.getOrElse(index) { 0 } and SceneStarFlags.DRIFTING != 0
            }
            .mapNotNull { index ->
                val atom = atomById[scene.starAtomIds[index]] ?: return@mapNotNull null
                UniverseSemanticItem(
                    kind = UniverseSemanticKind.ATOM,
                    id = atom.id,
                    description = "漂流记忆 ${atomTitle(atom)}",
                    priority =
                    2_000_000_000L +
                        (if (atom.pinned) 500_000_000L else 0L) +
                        (((atom.importance ?: 0.0) * 100_000.0).toLong()),
                )
            }
            .sortedWith(
                compareByDescending<UniverseSemanticItem> { it.priority }
                    .thenBy { it.id },
            )
            .take(MAX_ITEMS - result.size)
            .forEach(result::add)

        return result
    }

    private fun focusedItems(
        snapshot: UniverseSnapshot,
        scene: Scene,
        focusedGalaxyId: String,
        atomById: Map<String, MemoryAtom>,
    ): List<UniverseSemanticItem> {
        val reachable = scene.starAtomIds.toHashSet()
        return snapshot.membersByGalaxy[focusedGalaxyId]
            .orEmpty()
            .asSequence()
            .filter { it in reachable }
            .mapNotNull(atomById::get)
            .sortedWith(
                compareByDescending<MemoryAtom> { it.pinned }
                    .thenByDescending { it.importance ?: 0.0 }
                    .thenByDescending { it.lastRecalledAt ?: Long.MIN_VALUE }
                    .thenBy { it.id },
            )
            .take(MAX_ITEMS)
            .mapIndexed { index, atom ->
                UniverseSemanticItem(
                    kind = UniverseSemanticKind.ATOM,
                    id = atom.id,
                    description = "记忆 ${atomTitle(atom)}",
                    priority = 1_000_000_000L - index,
                )
            }
            .toList()
    }

    private fun atomTitle(atom: MemoryAtom): String =
        atom.topic
            ?.takeIf { it.isNotBlank() }
            ?: atom.statement.lineSequence().firstOrNull()?.take(48).orEmpty().ifBlank { "原子记忆" }
}

@Composable
fun UniverseSemanticsLayer(
    items: List<UniverseSemanticItem>,
    onActivate: (UniverseSemanticItem) -> Unit,
    modifier: Modifier = Modifier,
    scene: Scene? = null,
    camera: UniverseCamera? = null,
    restoreAtom: String? = null,
    highlightedAtomId: String? = null,
    onRestored: () -> Unit = {},
) {
    // These are semantic and keyboard targets. The existing canvas still owns gestures and
    // hit order, even when several 48 dp focus areas overlap on the sky.
    val keyboard = LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val returnFocus = remember { FocusRequester() }
    val targets = items.take(UniverseSemantics.MAX_ITEMS)
    LaunchedEffect(restoreAtom) {
        if (restoreAtom == null) return@LaunchedEffect
        if (targets.any { it.kind == UniverseSemanticKind.ATOM && it.id == restoreAtom }) {
            returnFocus.requestFocus()
        }
        onRestored()
    }
    Box(modifier.fillMaxSize()) {
        targets.forEach { item ->
            key(item.kind, item.id) {
                val galaxy = item.kind == UniverseSemanticKind.GALAXY
                val index = remember(scene, item.kind, item.id) {
                    if (galaxy) scene?.galaxyIds?.indexOf(item.id) ?: -1 else scene?.starAtomIds?.indexOf(item.id) ?: -1
                }
                val point = remember { ProjectionScratch() }
                var focused by remember { mutableStateOf(false) }
                Box(
                    Modifier
                        .offset {
                            if (index < 0 || scene == null || camera == null) return@offset IntOffset.Zero
                            UniverseProjection.projectPoint(
                                (if (galaxy) scene.galaxyWorldX[index] else scene.starWorldX[index]) - camera.targetX,
                                (if (galaxy) scene.galaxyWorldY[index] else scene.starWorldY[index]) - camera.targetY,
                                (if (galaxy) scene.galaxyWorldZ[index] else scene.starWorldZ[index]) - camera.targetZ,
                                scene.viewport.widthPx, scene.viewport.heightPx,
                                camera.yaw, camera.pitch, camera.zoom, point,
                                if (galaxy) scene.galaxyDepthBias[index] else scene.starDepthBias[index],
                            )
                            val half = 24.dp.roundToPx()
                            IntOffset(point.x.roundToInt() - half, point.y.roundToInt() - half)
                        }
                        .size(48.dp)
                        .testTag("memory.universe.semantic." + item.kind.name.lowercase() + "/" + item.id)
                        .semantics {
                            role = Role.Button
                            contentDescription = item.description
                            if (!galaxy && item.id == highlightedAtomId) selected = true
                            onClick(label = item.description) {
                                onActivate(item)
                                true
                            }
                        }
                        .then(if (!galaxy && restoreAtom == item.id) Modifier.focusRequester(returnFocus) else Modifier)
                        .onFocusChanged { focused = it.isFocused }
                        .focusRing(focused && keyboard)
                        .onKeyEvent { event ->
                            if (event.type == KeyEventType.KeyUp &&
                                (event.key == Key.Enter || event.key == Key.DirectionCenter || event.key == Key.Spacebar)
                            ) {
                                onActivate(item)
                                true
                            } else {
                                false
                            }
                        }
                        .focusable(),
                ) {}
            }
        }
    }
}
