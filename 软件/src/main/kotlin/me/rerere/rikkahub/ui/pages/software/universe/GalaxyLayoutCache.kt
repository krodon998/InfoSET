package me.rerere.rikkahub.ui.pages.software.universe

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class GalaxyLayoutPoint(
    val x: Float,
    val y: Float,
)

enum class GalaxyPlacementKind {
    STABLE,
    BIRTH,
    SPIN_OFF,
    MERGE,
}

data class GalaxyLayoutRequest(
    val galaxyId: String,
    val kind: GalaxyPlacementKind = GalaxyPlacementKind.STABLE,
    val sourceGalaxyIds: List<String> = emptyList(),
    val parentGalaxyId: String? = null,
    val mergeTargetGalaxyId: String? = null,
)

class GalaxyLayoutCache(
    private val file: File,
) {
    @Synchronized
    fun resolve(
        requests: Collection<GalaxyLayoutRequest>,
        couplings: Collection<TidalBridgeCandidate> = emptyList(),
        couplingRevision: Long? = null,
    ): Map<String, GalaxyLayoutPoint> {
        val cacheState = readState()
        val positions = cacheState.positions.toMutableMap()
        val ordered =
            requests
                .distinctBy { it.galaxyId }
                .sortedBy { it.galaxyId }

        val missing = ordered.filterNot { it.galaxyId in positions }.toMutableList()

        missing
            .filter { it.kind == GalaxyPlacementKind.STABLE }
            .forEach { request ->
                positions[request.galaxyId] = deterministicInitial(request.galaxyId)
            }
        missing.removeAll { it.galaxyId in positions }

        var changed = true
        while (missing.isNotEmpty() && changed) {
            changed = false
            val iterator = missing.iterator()
            while (iterator.hasNext()) {
                val request = iterator.next()
                val point = lineagePosition(request, positions)
                if (point != null) {
                    positions[request.galaxyId] = point
                    iterator.remove()
                    changed = true
                }
            }
        }

        missing.forEach { request ->
            positions[request.galaxyId] = deterministicInitial(request.galaxyId)
        }

        if (couplingRevision != null && couplingRevision != cacheState.couplingRevision) {
            applyCouplingPulls(positions, couplings)
        }
        writeState(
            positions = positions,
            couplingRevision = couplingRevision ?: cacheState.couplingRevision,
        )

        return ordered.associate { request ->
            request.galaxyId to checkNotNull(positions[request.galaxyId])
        }
    }

    @Synchronized
    fun read(): Map<String, GalaxyLayoutPoint> = readState().positions

    @Synchronized
    fun clear() {
        file.delete()
    }

    private fun lineagePosition(
        request: GalaxyLayoutRequest,
        positions: Map<String, GalaxyLayoutPoint>,
    ): GalaxyLayoutPoint? =
        when (request.kind) {
            GalaxyPlacementKind.STABLE -> deterministicInitial(request.galaxyId)
            GalaxyPlacementKind.BIRTH -> {
                val anchors = request.sourceGalaxyIds.mapNotNull(positions::get)
                if (anchors.isEmpty()) {
                    null
                } else {
                    val center =
                        GalaxyLayoutPoint(
                            x = anchors.map { it.x }.average().toFloat(),
                            y = anchors.map { it.y }.average().toFloat(),
                        )
                    center.plus(deterministicOffset(request.galaxyId, BIRTH_OFFSET))
                }
            }
            GalaxyPlacementKind.SPIN_OFF -> {
                request.parentGalaxyId
                    ?.let(positions::get)
                    ?.plus(deterministicOffset(request.galaxyId, SPIN_OFF_OFFSET))
            }
            GalaxyPlacementKind.MERGE ->
                request.mergeTargetGalaxyId?.let(positions::get)
        }?.clamped()

    private fun applyCouplingPulls(
        positions: MutableMap<String, GalaxyLayoutPoint>,
        couplings: Collection<TidalBridgeCandidate>,
    ) {
        couplings
            .asSequence()
            .filter { it.strength > Coupling.BRIDGE_THRESHOLD }
            .sortedWith(
                compareByDescending<TidalBridgeCandidate> { it.strength }
                    .thenBy { it.galaxyA }
                    .thenBy { it.galaxyB },
            )
            .forEach { link ->
                val a = positions[link.galaxyA] ?: return@forEach
                val b = positions[link.galaxyB] ?: return@forEach
                val normalized =
                    ((link.strength - Coupling.BRIDGE_THRESHOLD) /
                        (1.0 - Coupling.BRIDGE_THRESHOLD))
                        .coerceIn(0.0, 1.0)
                        .toFloat()
                val fraction = MAX_ENDPOINT_PULL_FRACTION * normalized
                val dx = (b.x - a.x) * fraction
                val dy = (b.y - a.y) * fraction
                positions[link.galaxyA] = GalaxyLayoutPoint(a.x + dx, a.y + dy).clamped()
                positions[link.galaxyB] = GalaxyLayoutPoint(b.x - dx, b.y - dy).clamped()
            }
    }

    private fun deterministicInitial(galaxyId: String): GalaxyLayoutPoint {
        val ordinal = (stablePositiveHash(galaxyId, 0x5A17) % GOLDEN_BUCKETS).toFloat()
        val angle = ordinal * GOLDEN_ANGLE
        val radius =
            MIN_RADIUS +
                (MAX_RADIUS - MIN_RADIUS) * stableUnit(galaxyId, 0x27D4EB2D)
        return GalaxyLayoutPoint(
            x = cos(angle) * radius,
            y = sin(angle) * radius,
        )
    }

    private fun deterministicOffset(
        galaxyId: String,
        magnitude: Float,
    ): GalaxyLayoutPoint {
        val angle = stableUnit(galaxyId, 0x165667B1) * (2f * PI.toFloat())
        return GalaxyLayoutPoint(
            x = cos(angle) * magnitude,
            y = sin(angle) * magnitude,
        )
    }

    private fun readState(): CacheState {
        if (!file.isFile) return CacheState()
        return runCatching {
            val root = Json.parseToJsonElement(file.readText()).jsonObject
            val positionsJson = root["positions"]?.jsonObject ?: emptyMap()
            val positions =
                positionsJson.entries
                    .mapNotNull { (id, element) ->
                        val value = element.jsonObject
                        val x = value["x"]?.jsonPrimitive?.content?.toFloatOrNull()
                        val y = value["y"]?.jsonPrimitive?.content?.toFloatOrNull()
                        if (x == null || y == null) null else id to GalaxyLayoutPoint(x, y)
                    }
                    .toMap()
            CacheState(
                positions = positions,
                couplingRevision =
                    root["couplingRevision"]?.jsonPrimitive?.content?.toLongOrNull(),
            )
        }.getOrDefault(CacheState())
    }

    private fun writeState(
        positions: Map<String, GalaxyLayoutPoint>,
        couplingRevision: Long?,
    ) {
        val parent = checkNotNull(file.absoluteFile.parentFile)
        parent.mkdirs()
        val root =
            buildJsonObject {
                put("version", CACHE_VERSION)
                couplingRevision?.let { put("couplingRevision", it) }
                put(
                    "positions",
                    buildJsonObject {
                        positions.toSortedMap().forEach { (id, point) ->
                            put(
                                id,
                                buildJsonObject {
                                    put("x", point.x)
                                    put("y", point.y)
                                },
                            )
                        }
                    },
                )
            }
        val temp = File(parent, file.name + ".tmp")
        temp.writeText(root.toString())
        if (!temp.renameTo(file)) {
            file.writeText(temp.readText())
            temp.delete()
        }
    }

    private fun GalaxyLayoutPoint.plus(other: GalaxyLayoutPoint) =
        GalaxyLayoutPoint(x + other.x, y + other.y)

    private fun GalaxyLayoutPoint.clamped() =
        GalaxyLayoutPoint(
            x = x.coerceIn(-MAX_ABS_COORDINATE, MAX_ABS_COORDINATE),
            y = y.coerceIn(-MAX_ABS_COORDINATE, MAX_ABS_COORDINATE),
        )

    private fun stableUnit(
        value: String,
        salt: Int,
    ): Float =
        stablePositiveHash(value, salt).toFloat() / Int.MAX_VALUE.toFloat()

    private fun stablePositiveHash(
        value: String,
        salt: Int,
    ): Int = (value.hashCode() xor salt) and Int.MAX_VALUE

    private data class CacheState(
        val positions: Map<String, GalaxyLayoutPoint> = emptyMap(),
        val couplingRevision: Long? = null,
    )

    companion object {
        private const val CACHE_VERSION = 1
        private const val GOLDEN_BUCKETS = 4096
        private const val GOLDEN_ANGLE = 2.3999631f
        private const val MIN_RADIUS = 0.48f
        private const val MAX_RADIUS = 0.72f
        private const val BIRTH_OFFSET = 0.07f
        private const val SPIN_OFF_OFFSET = 0.10f
        private const val MAX_ABS_COORDINATE = 0.88f

        // Each endpoint moves at most 2.5% of the current pair distance,
        // so one coupling update can reduce pair separation by at most 5%.
        private const val MAX_ENDPOINT_PULL_FRACTION = 0.025f

        fun forMemory(
            filesDir: File,
            memoryId: String,
        ): GalaxyLayoutCache {
            val safeId = memoryId.replace('/', '_').replace('\\', '_')
            val directory = File(filesDir, "memory-universe")
            return GalaxyLayoutCache(File(directory, "layout-" + safeId + ".json"))
        }
    }
}


fun galaxyLayoutRequests(snapshot: UniverseSnapshot): List<GalaxyLayoutRequest> {
    val lineageByChild = snapshot.lineage.groupBy { it.childId }
    return snapshot.activeGalaxies.map { galaxy ->
        val spinOff =
            lineageByChild[galaxy.id]
                .orEmpty()
                .filter { it.kind == "SPIN_OFF" }
                .maxWithOrNull(compareBy({ it.createdAt }, { it.changeId }))
        if (spinOff != null) {
            GalaxyLayoutRequest(
                galaxyId = galaxy.id,
                kind = GalaxyPlacementKind.SPIN_OFF,
                parentGalaxyId = spinOff.parentId,
            )
        } else {
            val sourceIds =
                snapshot.membersByGalaxy[galaxy.id]
                    .orEmpty()
                    .asSequence()
                    .flatMap { atomId ->
                        snapshot.activeMembershipsByAtom[atomId].orEmpty().asSequence()
                    }
                    .map { it.galaxyId }
                    .filter { it != galaxy.id }
                    .distinct()
                    .sorted()
                    .toList()
            if (sourceIds.isEmpty()) {
                GalaxyLayoutRequest(galaxyId = galaxy.id)
            } else {
                GalaxyLayoutRequest(
                    galaxyId = galaxy.id,
                    kind = GalaxyPlacementKind.BIRTH,
                    sourceGalaxyIds = sourceIds,
                )
            }
        }
    }
}
