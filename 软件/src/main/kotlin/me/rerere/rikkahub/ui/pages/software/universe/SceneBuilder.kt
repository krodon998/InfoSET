package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.memoryVisualTime

object SceneBuilder {
    fun build(
        snapshot: UniverseSnapshot,
        viewport: UniverseViewport,
        mode: UniverseSceneMode,
        focusedGalaxyId: String? = null,
    ): Scene {
        require(viewport.widthPx >= 0f && viewport.heightPx >= 0f)

        val galaxies =
            when (mode) {
                UniverseSceneMode.OVERVIEW -> snapshot.activeGalaxies
                UniverseSceneMode.FOCUSED ->
                    snapshot.activeGalaxies.filter { it.id == focusedGalaxyId }.take(1)
            }
        val effectiveFocus =
            if (mode == UniverseSceneMode.FOCUSED) galaxies.firstOrNull()?.id else null
        val galaxyCount = galaxies.size
        val galaxyIndexById = galaxies.mapIndexed { index, galaxy -> galaxy.id to index }.toMap()
        val atomById = snapshot.atoms.associateBy(MemoryAtom::id)

        val galaxyWorldX = FloatArray(galaxyCount)
        val galaxyWorldY = FloatArray(galaxyCount)
        val galaxyWorldZ = FloatArray(galaxyCount)
        val galaxyExtent = FloatArray(galaxyCount)
        val galaxyColorBuckets = ByteArray(galaxyCount)
        val galaxyMemberCounts = IntArray(galaxyCount)
        val galaxyNames = Array(galaxyCount) { "" }

        galaxies.forEachIndexed { index, galaxy ->
            val origin = galaxyWorldCenter(galaxy.id, index, galaxyCount)
            galaxyWorldX[index] = origin.x
            galaxyWorldY[index] = origin.y
            galaxyWorldZ[index] = origin.z
            galaxyExtent[index] = galaxyLocalScale(galaxyCount)
            galaxyColorBuckets[index] = galaxyColorBucket(galaxy.colorKey, galaxy.id)
            galaxyMemberCounts[index] = snapshot.membersByGalaxy[galaxy.id].orEmpty().size
            galaxyNames[index] = galaxy.name
        }

        val stars = mutableListOf<StarBuild>()
        val ownerByAtom =
            if (mode == UniverseSceneMode.OVERVIEW) {
                snapshot.activeMembershipsByAtom.mapValues { (_, memberships) ->
                    memberships.firstOrNull()?.galaxyId
                }
            } else {
                emptyMap()
            }

        galaxies.forEachIndexed { galaxyIndex, galaxy ->
            val members =
                snapshot.membersByGalaxy[galaxy.id]
                    .orEmpty()
                    .mapNotNull(atomById::get)
                    .sortedWith(compareBy<MemoryAtom>({ memoryVisualTime(it) }, { it.id }))
            val displayedMembers =
                if (mode == UniverseSceneMode.OVERVIEW) {
                    members.filter { ownerByAtom[it.id] == galaxy.id }
                } else {
                    members
                }
            val firstTime = displayedMembers.firstOrNull()?.let(::memoryVisualTime) ?: 0L
            val lastTime = displayedMembers.lastOrNull()?.let(::memoryVisualTime) ?: firstTime
            val coreId = displayedMembers.firstOrNull()?.id
            val origin =
                WorldPoint(
                    galaxyWorldX[galaxyIndex],
                    galaxyWorldY[galaxyIndex],
                    galaxyWorldZ[galaxyIndex],
                )
            val localScale = galaxyExtent[galaxyIndex]

            displayedMembers.forEachIndexed { index, atom ->
                stars +=
                    buildGalaxyStar(
                        atom = atom,
                        index = index,
                        count = displayedMembers.size,
                        firstTime = firstTime,
                        lastTime = lastTime,
                        coreId = coreId,
                        origin = origin,
                        localScale = localScale,
                        galaxy = galaxy,
                        galaxyIndex = galaxyIndex,
                    )
            }
        }

        if (mode == UniverseSceneMode.OVERVIEW) {
            snapshot.driftingAtoms.forEachIndexed { index, atom ->
                stars += buildDriftingStar(atom, index, snapshot.driftingAtoms.size)
            }
        }

        val starIndexByAtom = stars.mapIndexed { index, star -> star.atom.id to index }.toMap()
        val relationPairs = mutableListOf<Pair<Int, Int>>()
        val relationKeys = hashSetOf<Long>()
        stars.forEachIndexed { fromIndex, star ->
            star.atom.relations.forEach { relationId ->
                val toIndex = starIndexByAtom[relationId] ?: return@forEach
                if (toIndex == fromIndex) return@forEach
                val low = minOf(fromIndex, toIndex)
                val high = maxOf(fromIndex, toIndex)
                val key = (low.toLong() shl 32) xor high.toLong()
                if (relationKeys.add(key)) relationPairs += low to high
            }
        }

        val secondaryMemberships = mutableListOf<Pair<Int, Int>>()
        if (mode == UniverseSceneMode.OVERVIEW) {
            stars.forEachIndexed { starIndex, star ->
                if (star.galaxyIndex < 0) return@forEachIndexed
                snapshot.activeMembershipsByAtom[star.atom.id]
                    .orEmpty()
                    .drop(1)
                    .forEach { membership ->
                        galaxyIndexById[membership.galaxyId]?.let { targetGalaxy ->
                            secondaryMemberships += starIndex to targetGalaxy
                        }
                    }
            }
        }

        val dust = mutableListOf<DustBuild>()
        galaxies.forEachIndexed { galaxyIndex, galaxy ->
            val origin =
                WorldPoint(
                    galaxyWorldX[galaxyIndex],
                    galaxyWorldY[galaxyIndex],
                    galaxyWorldZ[galaxyIndex],
                )
            val extent = galaxyExtent[galaxyIndex]
            val dustCount =
                if (mode == UniverseSceneMode.OVERVIEW) {
                    34
                } else {
                    (128 + galaxyMemberCounts[galaxyIndex] * 3).coerceAtMost(220)
                }
            repeat(dustCount) { dustIndex ->
                val progress = (dustIndex + .5f) / dustCount
                val branch = (dustIndex and 1) * PI.toFloat()
                val jitter = hashSigned(galaxy.id + ":" + dustIndex, 0x42A7D31) * .28f
                val radialJitter =
                    1f + hashSigned(galaxy.id + ":" + dustIndex, 0x19C6A13) * .18f
                val angle = progress * ARM_TURN + branch + jitter
                val radius = spiralRadius(progress) * extent * radialJitter
                val yJitter =
                    hashSigned(galaxy.id + ":" + dustIndex, 0x5B82E49) *
                        extent *
                        if (mode == UniverseSceneMode.OVERVIEW) .075f else .045f
                val world =
                    galaxyLocalToWorld(
                        galaxyId = galaxy.id,
                        origin = origin,
                        localX = cos(angle) * radius,
                        localY = yJitter,
                        localZ = sin(angle) * radius,
                    )
                dust +=
                    DustBuild(
                        world = world,
                        sizeBucket =
                            when {
                                dustIndex % 11 == 0 -> 2
                                dustIndex % 5 == 0 -> 1
                                else -> 0
                            },
                        galaxyIndex = galaxyIndex,
                    )
            }
        }

        return Scene(
            sourceVersion = snapshot.version,
            viewport = viewport,
            mode = mode,
            focusedGalaxyId = effectiveFocus,
            galaxyIds = Array(galaxyCount) { galaxies[it].id },
            galaxyNames = galaxyNames,
            galaxyWorldX = galaxyWorldX,
            galaxyWorldY = galaxyWorldY,
            galaxyWorldZ = galaxyWorldZ,
            galaxyExtent = galaxyExtent,
            galaxyColorBuckets = galaxyColorBuckets,
            galaxyMemberCounts = galaxyMemberCounts,
            galaxyLabelIndices = IntArray(galaxyCount) { it },
            starAtomIds = Array(stars.size) { stars[it].atom.id },
            starWorldX = FloatArray(stars.size) { stars[it].world.x },
            starWorldY = FloatArray(stars.size) { stars[it].world.y },
            starWorldZ = FloatArray(stars.size) { stars[it].world.z },
            starBaseRadius = FloatArray(stars.size) { stars[it].baseRadius },
            starAlpha = FloatArray(stars.size) { stars[it].alpha },
            starColorBuckets = ByteArray(stars.size) { stars[it].colorBucket },
            starFlags = IntArray(stars.size) { stars[it].flags },
            starGalaxyIndex = IntArray(stars.size) { stars[it].galaxyIndex },
            relationFromStar = IntArray(relationPairs.size) { relationPairs[it].first },
            relationToStar = IntArray(relationPairs.size) { relationPairs[it].second },
            secondaryMembershipStar =
                IntArray(secondaryMemberships.size) { secondaryMemberships[it].first },
            secondaryMembershipGalaxy =
                IntArray(secondaryMemberships.size) { secondaryMemberships[it].second },
            dustWorldX = FloatArray(dust.size) { dust[it].world.x },
            dustWorldY = FloatArray(dust.size) { dust[it].world.y },
            dustWorldZ = FloatArray(dust.size) { dust[it].world.z },
            dustSizeBuckets = ByteArray(dust.size) { dust[it].sizeBucket.toByte() },
            dustGalaxyIndex = IntArray(dust.size) { dust[it].galaxyIndex },
        )
    }
}

private data class WorldPoint(
    val x: Float,
    val y: Float,
    val z: Float,
)

private data class StarBuild(
    val atom: MemoryAtom,
    val world: WorldPoint,
    val baseRadius: Float,
    val alpha: Float,
    val colorBucket: Byte,
    val flags: Int,
    val galaxyIndex: Int,
)

private data class DustBuild(
    val world: WorldPoint,
    val sizeBucket: Int,
    val galaxyIndex: Int,
)

private fun buildGalaxyStar(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    firstTime: Long,
    lastTime: Long,
    coreId: String?,
    origin: WorldPoint,
    localScale: Float,
    galaxy: UniverseGalaxy,
    galaxyIndex: Int,
): StarBuild {
    val core = atom.id == coreId
    val world =
        if (core) {
            origin
        } else {
            val atomTime = memoryVisualTime(atom)
            val timeProgress =
                if (lastTime > firstTime) {
                    ((atomTime - firstTime).toDouble() / (lastTime - firstTime).toDouble())
                        .toFloat()
                        .coerceIn(0f, 1f)
                } else {
                    if (count <= 1) 0f else index.toFloat() / (count - 1).toFloat()
                }
            val radial = spiralRadius(timeProgress)
            val branch = (index and 1) * PI.toFloat()
            val spin = timeProgress * ARM_TURN
            val jitterKey = galaxy.id + "\u001f" + atom.id
            val angleJitter = hashSigned(jitterKey, 0x13C6EF37) * .24f
            val radialJitter =
                hashSigned(jitterKey, 0x4A39B70D) * (.025f + radial * .07f)
            val radius = (radial + radialJitter).coerceIn(.04f, 1f)
            val angle = branch + spin + angleJitter
            val localX = cos(angle) * radius
            val localZ = sin(angle) * radius
            val localY = hashSigned(jitterKey, 0x5F356495) * (.018f + radius * .045f)
            galaxyLocalToWorld(
                galaxyId = galaxy.id,
                origin = origin,
                localX = localX * localScale,
                localY = localY * localScale,
                localZ = localZ * localScale,
            )
        }

    var flags = 0
    if (core) flags = flags or SceneStarFlags.CORE
    if (atom.pinned) flags = flags or SceneStarFlags.PINNED
    return StarBuild(
        atom = atom,
        world = world,
        baseRadius = legacyStarRadius(atom, core) * starLocalRadiusScale(localScale),
        alpha = legacyStarAlpha(atom),
        colorBucket = galaxyColorBucket(galaxy.colorKey, galaxy.id),
        flags = flags,
        galaxyIndex = galaxyIndex,
    )
}

private fun buildDriftingStar(
    atom: MemoryAtom,
    index: Int,
    count: Int,
): StarBuild {
    val base = if (count <= 1) 0f else index.toFloat() / count.toFloat()
    val angle = base * PI.toFloat() * 2f + hashSigned(atom.id, 0x24A9B55D) * .20f
    val radius = .94f + hashSigned(atom.id, 0x6D5A56A9) * .07f
    val world =
        WorldPoint(
            x = cos(angle) * radius,
            y = hashSigned(atom.id, 0x37F4A7C1) * .16f,
            z = sin(angle) * radius,
        )
    var flags = SceneStarFlags.DRIFTING
    if (atom.pinned) flags = flags or SceneStarFlags.PINNED
    return StarBuild(
        atom = atom,
        world = world,
        baseRadius = legacyStarRadius(atom, core = false) * .82f,
        alpha = legacyStarAlpha(atom),
        colorBucket = COLOR_BUCKET_ACCENT,
        flags = flags,
        galaxyIndex = -1,
    )
}

private fun galaxyLocalToWorld(
    galaxyId: String,
    origin: WorldPoint,
    localX: Float,
    localY: Float,
    localZ: Float,
): WorldPoint {
    val inclination = .48f + hash01(galaxyId, 0x2156A33) * .62f
    val rotation = hash01(galaxyId, 0x73B9C5D) * PI.toFloat() * 2f

    val y1 = localY * cos(inclination) - localZ * sin(inclination)
    val z1 = localY * sin(inclination) + localZ * cos(inclination)
    val x2 = localX * cos(rotation) - z1 * sin(rotation)
    val z2 = localX * sin(rotation) + z1 * cos(rotation)
    return WorldPoint(
        x = origin.x + x2,
        y = origin.y + y1,
        z = origin.z + z2,
    )
}

private fun galaxyWorldCenter(
    galaxyId: String,
    index: Int,
    count: Int,
): WorldPoint {
    if (count <= 1) return WorldPoint(0f, 0f, 0f)
    val angle = index * 2.399963f
    val ring = .53f + .20f * ((index * .618034f) % 1f)
    return WorldPoint(
        x = cos(angle) * ring,
        y = hashSigned(galaxyId, 0x66A4C217) * .08f,
        z = sin(angle) * ring,
    )
}

private fun galaxyLocalScale(count: Int): Float =
    when {
        count <= 1 -> .96f
        count == 2 -> .47f
        count <= 4 -> .34f
        else -> .27f
    }

private fun starLocalRadiusScale(localScale: Float): Float =
    (.76f + localScale * .28f).coerceIn(.78f, 1f)

private fun legacyStarRadius(
    atom: MemoryAtom,
    core: Boolean,
): Float {
    val activity =
        (ln(1.0 + atom.recallCount + atom.surfaceCount) / ln(10.0))
            .toFloat()
            .coerceIn(0f, 1.6f)
    val importance = (atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
    val tierBonus =
        when {
            core -> 2.4f
            atom.pinned || importance >= .90f -> 1.8f
            importance >= .70f -> .9f
            else -> 0f
        }
    return (
        1.8f +
            atom.activation.toFloat().coerceIn(0f, 1f) * 2.1f +
            importance * 2.5f +
            activity * .95f +
            tierBonus
        )
}

private fun legacyStarAlpha(atom: MemoryAtom): Float {
    val activity =
        (ln(1.0 + atom.recallCount + atom.surfaceCount) / ln(10.0))
            .toFloat()
            .coerceIn(0f, 1.5f)
    val activation = atom.activation.toFloat().coerceIn(0f, 1f)
    val importance = (atom.importance ?: .5).toFloat().coerceIn(0f, 1f)
    return (.18f + activation * .38f + activity * .10f + importance * .20f)
        .coerceIn(.20f, .94f)
}

private fun galaxyColorBucket(
    colorKey: String?,
    fallbackKey: String,
): Byte {
    return when (colorKey?.trim()?.lowercase()) {
        "gold", "amber", "金" -> 3
        "ice", "cyan", "冰" -> 1
        "violet", "purple", "紫" -> 5
        "silver", "银" -> 2
        "blue", "cobalt", "蓝" -> 0
        else -> ((colorKey ?: fallbackKey).hashCode().ushr(1) % COLOR_BUCKET_COUNT).toByte()
    }
}

private fun spiralRadius(progress: Float): Float =
    exp(.22f * ARM_TURN * (progress - 1f))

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
private const val COLOR_BUCKET_COUNT = 6
private const val COLOR_BUCKET_ACCENT: Byte = -1
