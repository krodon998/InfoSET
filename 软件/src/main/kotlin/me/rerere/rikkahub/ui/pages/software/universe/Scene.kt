package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.runtime.Immutable
import me.rerere.rikkahub.data.datastore.GraphEdgeStyle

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
data class FocusedSceneInputs(
    val graphEdgeStyles: Map<String, GraphEdgeStyle> = emptyMap(),
    val nowMillis: Long = 0L,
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
    val starCoreScore: FloatArray = FloatArray(starAtomIds.size),
    val starWarmth: FloatArray = FloatArray(starAtomIds.size),
    val starSharpness: FloatArray = FloatArray(starAtomIds.size) { 1f },
    val starGlowRatio: FloatArray = FloatArray(starAtomIds.size) { 1f },
    val starAccretionThickness: FloatArray = FloatArray(starAtomIds.size),
    val starLifecycle: ByteArray = ByteArray(starAtomIds.size) { StarLifecycleCode.ACTIVE },
    val relationWeight: FloatArray = FloatArray(relationFromStar.size) { 0.5f },
    val relationFlags: IntArray = IntArray(relationFromStar.size),
    val companionOwnerStar: IntArray = intArrayOf(),
    val companionColorBuckets: ByteArray = byteArrayOf(),
    val companionOffsetX: FloatArray = floatArrayOf(),
    val companionOffsetY: FloatArray = floatArrayOf(),
    val companionGalaxyNames: Array<String> = emptyArray(),
    val localDisc: Boolean = false,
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
    const val BULGE: Int = 1 shl 4
    const val MARKDOWN: Int = 1 shl 5
    const val WHITE_DWARF: Int = 1 shl 6
    const val ACCRETION: Int = 1 shl 7
    const val BINARY: Int = 1 shl 8
    const val MULTIPLE: Int = 1 shl 9
}

object RelationSceneFlags {
    const val PINNED: Int = 1
    const val STELLAR_SYSTEM: Int = 1 shl 1
}

object StarLifecycleCode {
    const val ACTIVE: Byte = 0
    const val COOLING: Byte = 1
    const val DORMANT: Byte = 2
    const val WHITE_DWARF: Byte = 3

    internal fun of(value: StarLifecycleVisual): Byte =
        when (value) {
            StarLifecycleVisual.ACTIVE -> ACTIVE
            StarLifecycleVisual.COOLING -> COOLING
            StarLifecycleVisual.DORMANT -> DORMANT
            StarLifecycleVisual.WHITE_DWARF -> WHITE_DWARF
        }
}

@Immutable
data class SkyNeighbour(
    val id: String,
    val x: Float,
    val y: Float,
    val z: Float,
    val depthBias: Float,
    val extent: Float,
    val color: Int,
    val populated: Boolean,
    val parentScale: Float = 1f,
    val parentMagnification: Float = 1f,
)

internal fun Scene.neighboursOf(focus: Int): List<SkyNeighbour> =
    galaxyIds.indices.filter { it != focus }.map { i ->
        SkyNeighbour(
            galaxyIds[i],
            galaxyWorldX[i] - galaxyWorldX[focus],
            galaxyWorldY[i] - galaxyWorldY[focus],
            galaxyWorldZ[i] - galaxyWorldZ[focus],
            galaxyDepthBias[i],
            galaxyExtent[i],
            galaxyColorBuckets[i].toInt(),
            galaxyMemberCounts[i] > 0,
            galaxyExtent[focus] / GalaxyLens.DISC_RADIUS,
            GalaxyLens.magnification(galaxyExtent[focus], galaxyDepthBias[focus]),
        )
    }

/** Shared by stars, orbital rails and light, at both levels of detail. */
internal class GalaxyPlane(id: String) {
    private val tilt = .48f + seed(id, 0x2156A33) * .62f
    private val rotation = seed(id, 0x73B9C5D) * kotlin.math.PI.toFloat() * 2f
    private val ci = kotlin.math.cos(tilt)
    private val si = kotlin.math.sin(tilt)
    private val cr = kotlin.math.cos(rotation)
    private val sr = kotlin.math.sin(rotation)

    fun x(x: Float, y: Float, z: Float): Float = x * cr - (y * si + z * ci) * sr

    fun y(y: Float, z: Float): Float = y * ci - z * si

    fun z(x: Float, y: Float, z: Float): Float = x * sr + (y * si + z * ci) * cr

    private fun seed(id: String, salt: Int): Float {
        var x = id.hashCode() xor salt
        x = x xor (x ushr 16)
        x *= -0x7a143595
        x = x xor (x ushr 13)
        x *= -0x3d4d51cb
        x = x xor (x ushr 16)
        return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
    }
}
