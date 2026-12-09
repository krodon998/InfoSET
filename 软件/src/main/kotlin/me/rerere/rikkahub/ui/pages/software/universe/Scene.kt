package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable

@Immutable
data class UniverseViewport(
    val widthPx: Float,
    val heightPx: Float,
)

enum class UniverseSceneMode {
    OVERVIEW,
    FOCUSED,
}

@Immutable
data class Scene(
    val sourceVersion: Long,
    val viewport: UniverseViewport,
    val mode: UniverseSceneMode,
    val focusedGalaxyId: String?,
    val galaxyIds: Array<String>,
    val galaxyNames: Array<String>,
    val galaxyWorldX: FloatArray,
    val galaxyWorldY: FloatArray,
    val galaxyWorldZ: FloatArray,
    val galaxyExtent: FloatArray,
    val galaxyColorBuckets: ByteArray,
    val galaxyMemberCounts: IntArray,
    val galaxyLabelIndices: IntArray,
    val starAtomIds: Array<String>,
    val starWorldX: FloatArray,
    val starWorldY: FloatArray,
    val starWorldZ: FloatArray,
    val starBaseRadius: FloatArray,
    val starAlpha: FloatArray,
    val starColorBuckets: ByteArray,
    val starFlags: IntArray,
    val starGalaxyIndex: IntArray,
    val relationFromStar: IntArray,
    val relationToStar: IntArray,
    val secondaryMembershipStar: IntArray,
    val secondaryMembershipGalaxy: IntArray,
    val dustWorldX: FloatArray,
    val dustWorldY: FloatArray,
    val dustWorldZ: FloatArray,
    val dustSizeBuckets: ByteArray,
    val dustGalaxyIndex: IntArray,
)

object SceneStarFlags {
    const val CORE: Int = 1
    const val PINNED: Int = 1 shl 1
    const val DRIFTING: Int = 1 shl 2
}
