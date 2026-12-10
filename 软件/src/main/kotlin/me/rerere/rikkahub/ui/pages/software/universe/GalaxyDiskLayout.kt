package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.model.MemoryAtom
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

internal data class GalaxyDiskPlacement(
    val atomId: String,
    val coreScore: Double,
    val timeRank: Double,
    val radialKey: Double,
    val radialPercentile: Double,
    val radius: Float,
    val phaseRadians: Float,
    val timePhaseOffset: Float,
    val armIndex: Int,
    val heightJitter: Float,
    val inBulge: Boolean,
    val bulgeRank: Int?,
    val nucleus: Boolean,
)

internal data class GalaxyDiskLayoutResult(
    val placements: List<GalaxyDiskPlacement>,
    val nucleusAtomId: String?,
) {
    val byAtomId: Map<String, GalaxyDiskPlacement> by lazy {
        placements.associateBy(GalaxyDiskPlacement::atomId)
    }
}

/**
 * Pure P9 focused-Galaxy layout. Time contributes only through the required 20% radialKey term and
 * the bounded phase offset. Bulge membership and nucleus selection depend on coreScore, never age.
 */
internal object GalaxyDiskLayout {
    const val BULGE_THRESHOLD = 0.60
    const val MAX_BULGE_STARS = 24
    const val MAX_TIME_PHASE_RADIANS = 0.24f

    fun layout(
        members: List<MemoryAtom>,
        coreScoreByAtomId: Map<String, Double>,
    ): GalaxyDiskLayoutResult {
        val stableMembers =
            members
                .distinctBy(MemoryAtom::id)
                .sortedBy(MemoryAtom::id)
        if (stableMembers.isEmpty()) {
            return GalaxyDiskLayoutResult(emptyList(), null)
        }

        stableMembers.forEach { atom ->
            require(coreScoreByAtomId.containsKey(atom.id)) {
                "Missing coreScore for ${atom.id}"
            }
        }

        val timeOrder =
            stableMembers.sortedWith(
                compareBy<MemoryAtom>(
                    { visualTime(it) },
                    { it.id },
                )
            )
        val timeRankById =
            rank01(timeOrder.map(MemoryAtom::id))

        val radialKeyById =
            stableMembers.associate { atom ->
                val core = coreScoreByAtomId.getValue(atom.id).coerceIn(0.0, 1.0)
                val timeRank = timeRankById.getValue(atom.id)
                atom.id to (0.8 * (1.0 - core) + 0.2 * timeRank)
            }

        val radialOrder =
            stableMembers.sortedWith(
                compareBy<MemoryAtom>(
                    { radialKeyById.getValue(it.id) },
                    { it.id },
                )
            )
        val radialPercentileById =
            rank01(radialOrder.map(MemoryAtom::id))

        val nucleus =
            stableMembers.minWithOrNull(
                compareByDescending<MemoryAtom> { coreScoreByAtomId.getValue(it.id) }
                    .thenBy { visualTime(it) }
                    .thenBy { it.id },
            )

        val bulgeOrder =
            stableMembers
                .asSequence()
                .filter { coreScoreByAtomId.getValue(it.id) >= BULGE_THRESHOLD }
                .sortedWith(
                    compareByDescending<MemoryAtom> { coreScoreByAtomId.getValue(it.id) }
                        .thenBy { visualTime(it) }
                        .thenBy { it.id },
                )
                .take(MAX_BULGE_STARS)
                .toList()
        val bulgeRankById = bulgeOrder.mapIndexed { index, atom -> atom.id to index }.toMap()

        val timeOrdinalById = timeOrder.mapIndexed { index, atom -> atom.id to index }.toMap()
        val placements =
            stableMembers.map { atom ->
                val core = coreScoreByAtomId.getValue(atom.id).coerceIn(0.0, 1.0)
                val timeRank = timeRankById.getValue(atom.id)
                val percentile = radialPercentileById.getValue(atom.id)
                val radialKey = radialKeyById.getValue(atom.id)
                val nucleusStar = atom.id == nucleus?.id
                val bulgeRank = bulgeRankById[atom.id]
                val inBulge = bulgeRank != null
                val armIndex = timeOrdinalById.getValue(atom.id) and 1
                val timePhase =
                    ((timeRank - 0.5) * (MAX_TIME_PHASE_RADIANS * 2.0))
                        .toFloat()
                        .coerceIn(-MAX_TIME_PHASE_RADIANS, MAX_TIME_PHASE_RADIANS)
                val angleJitter = hashSigned(atom.id, ANGLE_JITTER_SALT) * 0.16f

                val radius =
                    when {
                        nucleusStar -> 0f
                        inBulge -> {
                            val denominator = (bulgeOrder.size - 1).coerceAtLeast(1)
                            val progress = bulgeRank.toFloat() / denominator.toFloat()
                            0.035f + progress * 0.145f
                        }
                        else -> {
                            val baseRadius =
                                exp(
                                    SPIRAL_GROWTH *
                                        ARM_TURN *
                                        (percentile.toFloat() - 1f),
                                )
                            val radialJitter =
                                hashSigned(atom.id, RADIAL_JITTER_SALT) *
                                    (0.025f + baseRadius * 0.07f)
                            (baseRadius + radialJitter).coerceIn(MIN_DISK_RADIUS, 1f)
                        }
                    }

                val phase =
                    armIndex * PI.toFloat() +
                        percentile.toFloat() * ARM_TURN +
                        timePhase +
                        angleJitter
                val height =
                    hashSigned(atom.id, HEIGHT_JITTER_SALT) *
                        (0.018f + radius * 0.045f)

                GalaxyDiskPlacement(
                    atomId = atom.id,
                    coreScore = core,
                    timeRank = timeRank,
                    radialKey = radialKey,
                    radialPercentile = percentile,
                    radius = radius,
                    phaseRadians = phase,
                    timePhaseOffset = timePhase,
                    armIndex = armIndex,
                    heightJitter = height,
                    inBulge = inBulge,
                    bulgeRank = bulgeRank,
                    nucleus = nucleusStar,
                )
            }

        return GalaxyDiskLayoutResult(
            placements = placements,
            nucleusAtomId = nucleus?.id,
        )
    }

    private fun rank01(idsInOrder: List<String>): Map<String, Double> {
        if (idsInOrder.isEmpty()) return emptyMap()
        if (idsInOrder.size == 1) return mapOf(idsInOrder.single() to 0.5)
        val denominator = (idsInOrder.size - 1).toDouble()
        return idsInOrder.mapIndexed { index, id -> id to index / denominator }.toMap()
    }

    private fun visualTime(atom: MemoryAtom): Long =
        atom.occurredAt ?: atom.importedAt ?: atom.createdAt

    private fun hashSigned(
        value: String,
        salt: Int,
    ): Float = hash01(value, salt) * 2f - 1f

    private fun hash01(
        value: String,
        salt: Int,
    ): Float {
        var x = value.hashCode() xor salt
        x = x xor (x ushr 16)
        x *= -0x7a143595
        x = x xor (x ushr 13)
        x *= -0x3d4d51cb
        x = x xor (x ushr 16)
        return (x ushr 1).toFloat() / Int.MAX_VALUE.toFloat()
    }

    private const val ARM_TURN = 10.053096f
    private const val SPIRAL_GROWTH = 0.22f
    private const val MIN_DISK_RADIUS = 0.22f
    private const val ANGLE_JITTER_SALT = 0x13C6EF37
    private const val RADIAL_JITTER_SALT = 0x4A39B70D
    private const val HEIGHT_JITTER_SALT = 0x5F356495
}
