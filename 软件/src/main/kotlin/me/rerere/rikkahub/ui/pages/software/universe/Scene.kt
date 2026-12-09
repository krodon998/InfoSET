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
data class OverviewSceneInputs(
    val galaxyPositions: Map<String, GalaxyLayoutPoint> = emptyMap(),
    val currentFocusGalaxyId: String? = null,
    val nowMillis: Long = 0L,
    val bridges: List<TidalBridgeCandidate> = emptyList(),
)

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
    val galaxyUnreadEventCounts: IntArray = IntArray(galaxyIds.size),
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
    val reviewGalaxyCount: Int = 0,
    val galaxyDepthBias: FloatArray = FloatArray(galaxyIds.size),
    val galaxyMorphology: ByteArray = ByteArray(galaxyIds.size) { GalaxyMorphologyCode.SPIRAL },
    val galaxyFlags: IntArray = IntArray(galaxyIds.size),
    val starDepthBias: FloatArray = FloatArray(starAtomIds.size),
    val dustDepthBias: FloatArray = FloatArray(dustWorldX.size),
    val bridgeFromGalaxy: IntArray = intArrayOf(),
    val bridgeToGalaxy: IntArray = intArrayOf(),
    val bridgeStrength: FloatArray = floatArrayOf(),
    val bridgeSharedAtomCount: IntArray = intArrayOf(),
    val bridgeCrossRelationCount: IntArray = intArrayOf(),
    val bridgeEvidenceStar: IntArray = intArrayOf(),
    val bridgeEvidenceBridge: IntArray = intArrayOf(),
)

object GalaxyMorphologyCode {
    const val SPIRAL: Byte = 0
    const val ELLIPTICAL: Byte = 1
    const val IRREGULAR: Byte = 2
    const val RING: Byte = 3
    const val DWARF: Byte = 4

    fun of(value: GalaxyMorphology): Byte =
        when (value) {
            GalaxyMorphology.SPIRAL -> SPIRAL
            GalaxyMorphology.ELLIPTICAL -> ELLIPTICAL
            GalaxyMorphology.IRREGULAR -> IRREGULAR
            GalaxyMorphology.RING -> RING
            GalaxyMorphology.DWARF -> DWARF
        }
}

object GalaxySceneFlags {
    const val DORMANT: Int = 1
    const val CURRENT_FOCUS: Int = 1 shl 1
    const val NEAR_FIELD: Int = 1 shl 2
    const val FAR_FIELD: Int = 1 shl 3
}

object SceneStarFlags {
    const val CORE: Int = 1
    const val PINNED: Int = 1 shl 1
    const val DRIFTING: Int = 1 shl 2
    const val REVIEW_ONLY: Int = 1 shl 3
}
