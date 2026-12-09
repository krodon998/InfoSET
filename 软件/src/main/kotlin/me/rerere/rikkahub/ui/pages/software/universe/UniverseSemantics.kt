package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot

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
) {
    Column(modifier) {
        items.take(UniverseSemantics.MAX_ITEMS).forEach { item ->
            Box(
                Modifier
                    .size(1.dp)
                    .testTag(
                        "memory.universe.semantic." +
                            item.kind.name.lowercase() +
                            "/" +
                            item.id
                    )
                    .semantics {
                        role = Role.Button
                        contentDescription = item.description
                        onClick(label = item.description) {
                            onActivate(item)
                            true
                        }
                    },
            ) {}
        }
    }
}
