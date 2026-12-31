package me.rerere.rikkahub.data.memory.universe

import kotlinx.serialization.Serializable

@Serializable
data class GalaxySplitGroup(
    val name: String,
    val atomIds: Set<String>,
    val description: String? = null,
    val colorKey: String? = null,
    val formHint: String? = null,
    val id: String? = null,
)

@Serializable
internal data class PendingGalaxyOperation(
    val kind: String,
    val sourceIds: List<String>,
    val targetId: String? = null,
    val groups: List<GalaxySplitGroup> = emptyList(),
    val retireSource: Boolean = false,
    val reason: String? = null,
    val expectedRevisions: Map<String, Int> = emptyMap(),
    val undoChangeId: String? = null,
    val atomIds: List<String> = emptyList(),
    val oldAtomId: String? = null,
    val newAtomId: String? = null,
)
