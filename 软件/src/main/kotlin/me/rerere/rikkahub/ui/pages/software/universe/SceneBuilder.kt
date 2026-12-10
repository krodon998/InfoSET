package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.memoryVisualTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt

object SceneBuilder {
    fun build(
        snapshot: UniverseSnapshot,
        viewport: UniverseViewport,
        mode: UniverseSceneMode,
        focusedGalaxyId: String? = null,
        overviewInputs: OverviewSceneInputs? = null,
        focusedInputs: FocusedSceneInputs? = null,
    ): Scene {
        require(viewport.widthPx >= 0f && viewport.heightPx >= 0f)
        if (mode == UniverseSceneMode.FOCUSED && focusedInputs != null) {
            return buildFocusedP9(
                snapshot = snapshot,
                viewport = viewport,
                focusedGalaxyId = focusedGalaxyId,
                inputs = focusedInputs,
            )
        }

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
        val p8Overview = mode == UniverseSceneMode.OVERVIEW && overviewInputs != null

        val galaxyWorldX = FloatArray(galaxyCount)
        val galaxyWorldY = FloatArray(galaxyCount)
        val galaxyWorldZ = FloatArray(galaxyCount)
        val galaxyExtent = FloatArray(galaxyCount)
        val galaxyDepthBias = FloatArray(galaxyCount)
        val galaxyMorphology = ByteArray(galaxyCount) { GalaxyMorphologyCode.SPIRAL }
        val galaxyFlags = IntArray(galaxyCount)
        val galaxyColorBuckets = ByteArray(galaxyCount)
        val galaxyMemberCounts = IntArray(galaxyCount)
        val galaxyUnreadEventCounts = IntArray(galaxyCount)
        val galaxyNames = Array(galaxyCount) { "" }
        val maxMemberCount =
            galaxies.maxOfOrNull { snapshot.membersByGalaxy[it.id].orEmpty().size } ?: 0

        galaxies.forEachIndexed { index, galaxy ->
            val members =
                snapshot.membersByGalaxy[galaxy.id]
                    .orEmpty()
                    .mapNotNull(atomById::get)
            val dormant =
                members.isNotEmpty() &&
                    members.count { it.state == MemoryAtomState.DORMANT } * 5 >= members.size * 4
            val currentFocus =
                p8Overview && galaxy.id == overviewInputs?.currentFocusGalaxyId
            val recentRecall =
                p8Overview &&
                    overviewInputs!!.nowMillis > 0L &&
                    members.any { atom ->
                        atom.lastRecalledAt?.let {
                            overviewInputs.nowMillis - it in 0L..NEAR_FIELD_WINDOW_MS
                        } == true
                    }
            val nearField = currentFocus || recentRecall
            val farField = p8Overview && dormant && !nearField

            val origin =
                if (p8Overview) {
                    val point =
                        overviewInputs!!.galaxyPositions[galaxy.id]
                            ?: p8InitialGalaxyPoint(galaxy.id)
                    WorldPoint(
                        x = point.x,
                        y = hashSigned(galaxy.id, 0x66A4C217) * .08f,
                        z = point.y,
                    )
                } else {
                    galaxyWorldCenter(galaxy.id, index, galaxyCount)
                }

            val recentMergeAt =
                if (p8Overview) {
                    snapshot.lineage
                        .asSequence()
                        .filter { it.childId == galaxy.id && it.kind == "MERGE" }
                        .maxOfOrNull { it.createdAt }
                } else {
                    null
                }
            val morphology =
                if (p8Overview) {
                    GalaxyMorphologyResolver.resolve(
                        GalaxyMorphologyFacts(
                            memberCount = members.size,
                            galaxyCreatedAt = galaxy.createdAt,
                            earliestMemberAt = members.minOfOrNull(::memoryVisualTime),
                            latestMemberAt = members.maxOfOrNull(::memoryVisualTime),
                            meanStability =
                            members.mapNotNull { it.stability }.takeIf { it.isNotEmpty() }?.average(),
                            cohesion = null,
                            recentMergeAt = recentMergeAt,
                            formHint = galaxy.formHint,
                        ),
                        overviewInputs!!.nowMillis,
                    )
                } else {
                    GalaxyMorphology.SPIRAL
                }

            var flags = 0
            if (p8Overview && dormant) flags = flags or GalaxySceneFlags.DORMANT
            if (currentFocus) flags = flags or GalaxySceneFlags.CURRENT_FOCUS
            if (nearField) flags = flags or GalaxySceneFlags.NEAR_FIELD
            if (farField) flags = flags or GalaxySceneFlags.FAR_FIELD

            galaxyWorldX[index] = origin.x
            galaxyWorldY[index] = origin.y
            galaxyWorldZ[index] = origin.z
            galaxyExtent[index] =
                if (p8Overview) {
                    overviewGalaxyScale(members.size, maxMemberCount)
                } else {
                    galaxyLocalScale(galaxyCount)
                }
            galaxyDepthBias[index] =
                when {
                    nearField -> NEAR_FIELD_DEPTH_BIAS
                    farField -> FAR_FIELD_DEPTH_BIAS
                    else -> 0f
                }
            galaxyMorphology[index] = GalaxyMorphologyCode.of(morphology)
            galaxyFlags[index] = flags
            galaxyColorBuckets[index] = galaxyColorBucket(galaxy.colorKey, galaxy.id)
            galaxyMemberCounts[index] = members.size
            galaxyUnreadEventCounts[index] =
                snapshot.events.count {
                    it.seenAt == null && it.subjectId == galaxy.id
                }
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
            val depthBias = galaxyDepthBias[galaxyIndex]
            val alphaScale =
                when {
                    galaxyFlags[galaxyIndex] and GalaxySceneFlags.FAR_FIELD != 0 -> .52f
                    galaxyFlags[galaxyIndex] and GalaxySceneFlags.DORMANT != 0 -> .68f
                    galaxyFlags[galaxyIndex] and GalaxySceneFlags.NEAR_FIELD != 0 -> 1.06f
                    else -> 1f
                }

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
                        depthBias = depthBias,
                        alphaScale = alphaScale,
                    )
            }
        }

        if (mode == UniverseSceneMode.OVERVIEW) {
            val displayedDrifting =
                if (p8Overview) {
                    snapshot.driftingAtoms
                        .sortedWith(
                            compareByDescending<MemoryAtom> { it.pinned }
                                .thenByDescending { it.importance ?: 0.0 }
                                .thenByDescending { it.lastRecalledAt ?: Long.MIN_VALUE }
                                .thenBy { it.id },
                        )
                        .take(MAX_DRIFTING_STARS)
                } else {
                    snapshot.driftingAtoms
                }
            val reviewMemberIds =
                snapshot.reviewGalaxies
                    .asSequence()
                    .flatMap { snapshot.membersByGalaxy[it.id].orEmpty().asSequence() }
                    .toSet()
            val otherInactiveMemberIds =
                (snapshot.archivedGalaxies + snapshot.mergedGalaxies + snapshot.splitGalaxies)
                    .asSequence()
                    .flatMap { snapshot.membersByGalaxy[it.id].orEmpty().asSequence() }
                    .toSet()
            val relationNeighbors =
                if (p8Overview) buildRelationNeighbors(snapshot.atoms) else emptyMap()

            displayedDrifting.forEachIndexed { index, atom ->
                val affinityGalaxyIndex =
                    if (p8Overview) {
                        strongestAffinityGalaxyIndex(
                            atomId = atom.id,
                            relationNeighbors = relationNeighbors,
                            snapshot = snapshot,
                            galaxyIndexById = galaxyIndexById,
                        )
                    } else {
                        -1
                    }
                val affinityOrigin =
                    affinityGalaxyIndex.takeIf { it >= 0 }?.let {
                        WorldPoint(
                            galaxyWorldX[it],
                            galaxyWorldY[it],
                            galaxyWorldZ[it],
                        )
                    }
                val reviewOnly =
                    atom.id in reviewMemberIds && atom.id !in otherInactiveMemberIds
                stars +=
                    buildDriftingStar(
                        atom = atom,
                        index = index,
                        count = displayedDrifting.size,
                        affinityGalaxy =
                        affinityGalaxyIndex.takeIf { it >= 0 }?.let(galaxies::get),
                        affinityOrigin = affinityOrigin,
                        affinityExtent =
                        affinityGalaxyIndex.takeIf { it >= 0 }?.let(galaxyExtent::get) ?: 0f,
                        depthBias =
                        affinityGalaxyIndex.takeIf { it >= 0 }?.let(galaxyDepthBias::get) ?: 0f,
                        reviewOnly = reviewOnly,
                    )
            }
        }

        val starIndexByAtom = stars.mapIndexed { index, star -> star.atom.id to index }.toMap()
        val bridgeBuilds =
            if (p8Overview) {
                overviewInputs!!.bridges.mapNotNull { bridge ->
                    val from = galaxyIndexById[bridge.galaxyA] ?: return@mapNotNull null
                    val to = galaxyIndexById[bridge.galaxyB] ?: return@mapNotNull null
                    BridgeBuild(bridge, from, to)
                }
            } else {
                emptyList()
            }
        val bridgeEvidence = mutableListOf<Pair<Int, Int>>()
        bridgeBuilds.forEachIndexed { bridgeIndex, build ->
            (build.candidate.sharedAtomIds + build.candidate.relationEndpointAtomIds)
                .distinct()
                .sorted()
                .forEach { atomId ->
                    starIndexByAtom[atomId]?.let { starIndex ->
                        bridgeEvidence += starIndex to bridgeIndex
                    }
                }
        }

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
            val dormant =
                galaxyFlags[galaxyIndex] and GalaxySceneFlags.DORMANT != 0
            val ring =
                galaxyMorphology[galaxyIndex] == GalaxyMorphologyCode.RING
            val dustCount =
                if (mode == UniverseSceneMode.OVERVIEW) {
                    if (dormant) 18 else 34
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
                val baseRadius =
                    if (p8Overview && ring) {
                        .82f + hashSigned(galaxy.id + ":ring:" + dustIndex, 0x2A6F11D) * .08f
                    } else {
                        spiralRadius(progress)
                    }
                val radius = baseRadius * extent * radialJitter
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
                        depthBias = galaxyDepthBias[galaxyIndex],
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
            galaxyUnreadEventCounts = galaxyUnreadEventCounts,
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
            reviewGalaxyCount = snapshot.reviewGalaxies.size,
            galaxyDepthBias = galaxyDepthBias,
            galaxyMorphology = galaxyMorphology,
            galaxyFlags = galaxyFlags,
            starDepthBias = FloatArray(stars.size) { stars[it].depthBias },
            dustDepthBias = FloatArray(dust.size) { dust[it].depthBias },
            bridgeFromGalaxy = IntArray(bridgeBuilds.size) { bridgeBuilds[it].fromGalaxy },
            bridgeToGalaxy = IntArray(bridgeBuilds.size) { bridgeBuilds[it].toGalaxy },
            bridgeStrength = FloatArray(bridgeBuilds.size) { bridgeBuilds[it].candidate.strength.toFloat() },
            bridgeSharedAtomCount = IntArray(bridgeBuilds.size) { bridgeBuilds[it].candidate.sharedAtomIds.size },
            bridgeCrossRelationCount = IntArray(bridgeBuilds.size) { bridgeBuilds[it].candidate.crossRelationCount },
            bridgeEvidenceStar = IntArray(bridgeEvidence.size) { bridgeEvidence[it].first },
            bridgeEvidenceBridge = IntArray(bridgeEvidence.size) { bridgeEvidence[it].second },
        )
    }
}

private fun buildFocusedP9(
    snapshot: UniverseSnapshot,
    viewport: UniverseViewport,
    focusedGalaxyId: String?,
    inputs: FocusedSceneInputs,
): Scene {
    val galaxy =
        snapshot.activeGalaxies.firstOrNull { it.id == focusedGalaxyId }
            ?: return SceneBuilder.build(
                snapshot = snapshot,
                viewport = viewport,
                mode = UniverseSceneMode.FOCUSED,
                focusedGalaxyId = focusedGalaxyId,
                focusedInputs = null,
            )
    val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
    val members =
        snapshot.membersByGalaxy[galaxy.id]
            .orEmpty()
            .mapNotNull(atomById::get)
            .sortedWith(compareBy<MemoryAtom>({ memoryVisualTime(it) }, { it.id }))
    val coreResults =
        calculateGalaxyCoreScores(
            galaxyMembers = members,
            allAtoms = snapshot.atoms,
            sourceEdgeCounts = snapshot.sourceEdgeCounts,
            graphEdgeStyles = inputs.graphEdgeStyles,
        )
    val layout =
        GalaxyDiskLayout.layout(
            members = members,
            coreScoreByAtomId = coreResults.mapValues { (_, result) -> result.score },
        )
    val systems = GalaxyDiskLayout.stellarSystems(members, inputs.graphEdgeStyles)
    val localPoints = GalaxyDiskLayout.localPoints(layout, systems)
    val systemByAtom =
        buildMap<String, StellarSystem> {
            systems.forEach { system ->
                system.memberIds.forEach { atomId -> put(atomId, system) }
            }
        }
    val systemPairKeys =
        buildSet {
            systems.forEach { system ->
                for (left in 0 until system.memberIds.lastIndex) {
                    for (right in left + 1 until system.memberIds.size) {
                        add(starPairKey(system.memberIds[left], system.memberIds[right]))
                    }
                }
            }
        }
    val appearanceByAtom =
        members.associate { atom ->
            val core = coreResults.getValue(atom.id)
            atom.id to
                starAppearance(
                    atom = atom,
                    recallCount30d = snapshot.recallCount30d[atom.id] ?: 0,
                    sourceEdgeCount = core.factors.sourceEdgeCount,
                    incomingRelationCount = core.factors.incomingRelationCount,
                    nowMillis = inputs.nowMillis,
                )
        }
    val accretionIds =
        members
            .asSequence()
            .filter { appearanceByAtom.getValue(it.id).accretionDisk }
            .sortedWith(
                compareByDescending<MemoryAtom> { atom ->
                    val factors = coreResults.getValue(atom.id).factors
                    factors.sourceEdgeCount + factors.incomingRelationCount
                }.thenBy { it.id },
            )
            .take(MAX_ACCRETION_DISKS)
            .map(MemoryAtom::id)
            .toSet()

    val origin = WorldPoint(0f, 0f, 0f)
    val extent = .96f
    val stars =
        members.map { atom ->
            val placement = layout.byAtomId.getValue(atom.id)
            val local = localPoints.getValue(atom.id)
            val appearance = appearanceByAtom.getValue(atom.id)
            val system = systemByAtom[atom.id]
            var flags = 0
            if (placement.nucleus) flags = flags or SceneStarFlags.CORE
            if (placement.inBulge) flags = flags or SceneStarFlags.BULGE
            if (atom.pinned) flags = flags or SceneStarFlags.PINNED
            if (appearance.shape == StarShape.STAMP) flags = flags or SceneStarFlags.MARKDOWN
            if (appearance.whiteDwarf) flags = flags or SceneStarFlags.WHITE_DWARF
            if (atom.id in accretionIds) flags = flags or SceneStarFlags.ACCRETION
            if (system != null) {
                flags =
                    flags or
                        if (system.multiple) {
                            SceneStarFlags.MULTIPLE
                        } else {
                            SceneStarFlags.BINARY
                        }
            }
            StarBuild(
                atom = atom,
                world =
                    galaxyLocalToWorld(
                        galaxyId = galaxy.id,
                        origin = origin,
                        localX = local.x * extent,
                        localY = local.y * extent,
                        localZ = local.z * extent,
                    ),
                baseRadius = appearance.size * starLocalRadiusScale(extent),
                alpha = appearance.brightness,
                colorBucket = galaxyColorBucket(galaxy.colorKey, galaxy.id),
                flags = flags,
                galaxyIndex = 0,
                depthBias = 0f,
                coreScore = coreResults.getValue(atom.id).score.toFloat(),
                warmth = appearance.warmth,
                sharpness = appearance.sharpness,
                glowRatio = appearance.glowRatio,
                accretionThickness =
                    if (atom.id in accretionIds) appearance.accretionThickness else 0f,
                lifecycle = StarLifecycleCode.of(appearance.lifecycle),
            )
        }

    val starIndexByAtom = stars.mapIndexed { index, star -> star.atom.id to index }.toMap()
    val relations = mutableListOf<RelationBuild>()
    for (left in 0 until members.lastIndex) {
        val a = members[left]
        for (right in left + 1 until members.size) {
            val b = members[right]
            val aToB = b.id in a.relations
            val bToA = a.id in b.relations
            if (!aToB && !bToA) continue
            val from = starIndexByAtom.getValue(a.id)
            val to = starIndexByAtom.getValue(b.id)
            val style = inputs.graphEdgeStyles[me.rerere.rikkahub.data.datastore.graphEdgeKey(a.id, b.id)]
            var flags = 0
            if (style?.pinned == true) flags = flags or RelationSceneFlags.PINNED
            if (starPairKey(a.id, b.id) in systemPairKeys) {
                flags = flags or RelationSceneFlags.STELLAR_SYSTEM
            }
            val weight =
                ((style?.weight ?: .5f) * if (aToB && bToA) 1.2f else 1f) +
                    if (style?.pinned == true) .5f else 0f
            relations += RelationBuild(from, to, weight, flags)
        }
    }
    relations.sortWith(
        compareByDescending<RelationBuild> {
            Integer.bitCount(it.flags)
        }.thenByDescending { it.weight }
            .thenBy { it.from }
            .thenBy { it.to },
    )

    val galaxyById = snapshot.activeGalaxies.associateBy(UniverseGalaxy::id)
    val companions = mutableListOf<CompanionBuild>()
    stars.forEachIndexed { starIndex, star ->
        val secondary =
            snapshot.activeMembershipsByAtom[star.atom.id]
                .orEmpty()
                .asSequence()
                .filter { it.galaxyId != galaxy.id }
                .mapNotNull { membership -> galaxyById[membership.galaxyId] }
                .distinctBy(UniverseGalaxy::id)
                .take(MAX_COMPANIONS)
                .toList()
        val offsets = GalaxyDiskLayout.companionOffsets(star.atom.id, secondary.size)
        secondary.forEachIndexed { index, otherGalaxy ->
            val offset = offsets[index]
            companions +=
                CompanionBuild(
                    starIndex = starIndex,
                    colorBucket = galaxyColorBucket(otherGalaxy.colorKey, otherGalaxy.id),
                    offsetX = offset.x,
                    offsetY = offset.y,
                    galaxyName = otherGalaxy.name,
                )
        }
    }

    val dust = mutableListOf<DustBuild>()
    val dustCount = (128 + members.size * 3).coerceAtMost(220)
    repeat(dustCount) { dustIndex ->
        val progress = (dustIndex + .5f) / dustCount
        val branch = (dustIndex and 1) * PI.toFloat()
        val jitter = hashSigned(galaxy.id + ":" + dustIndex, 0x42A7D31) * .28f
        val radialJitter =
            1f + hashSigned(galaxy.id + ":" + dustIndex, 0x19C6A13) * .18f
        val angle = progress * ARM_TURN + branch + jitter
        val radius = spiralRadius(progress) * extent * radialJitter
        val yJitter =
            hashSigned(galaxy.id + ":" + dustIndex, 0x5B82E49) * extent * .045f
        dust +=
            DustBuild(
                world =
                    galaxyLocalToWorld(
                        galaxyId = galaxy.id,
                        origin = origin,
                        localX = cos(angle) * radius,
                        localY = yJitter,
                        localZ = sin(angle) * radius,
                    ),
                sizeBucket =
                    when {
                        dustIndex % 11 == 0 -> 2
                        dustIndex % 5 == 0 -> 1
                        else -> 0
                    },
                galaxyIndex = 0,
                depthBias = 0f,
            )
    }

    return Scene(
        sourceVersion = snapshot.version,
        viewport = viewport,
        mode = UniverseSceneMode.FOCUSED,
        focusedGalaxyId = galaxy.id,
        galaxyIds = arrayOf(galaxy.id),
        galaxyNames = arrayOf(galaxy.name),
        galaxyWorldX = floatArrayOf(0f),
        galaxyWorldY = floatArrayOf(0f),
        galaxyWorldZ = floatArrayOf(0f),
        galaxyExtent = floatArrayOf(extent),
        galaxyColorBuckets = byteArrayOf(galaxyColorBucket(galaxy.colorKey, galaxy.id)),
        galaxyMemberCounts = intArrayOf(members.size),
        galaxyUnreadEventCounts =
            intArrayOf(snapshot.events.count { it.seenAt == null && it.subjectId == galaxy.id }),
        galaxyLabelIndices = intArrayOf(0),
        starAtomIds = Array(stars.size) { stars[it].atom.id },
        starWorldX = FloatArray(stars.size) { stars[it].world.x },
        starWorldY = FloatArray(stars.size) { stars[it].world.y },
        starWorldZ = FloatArray(stars.size) { stars[it].world.z },
        starBaseRadius = FloatArray(stars.size) { stars[it].baseRadius },
        starAlpha = FloatArray(stars.size) { stars[it].alpha },
        starColorBuckets = ByteArray(stars.size) { stars[it].colorBucket },
        starFlags = IntArray(stars.size) { stars[it].flags },
        starGalaxyIndex = IntArray(stars.size),
        relationFromStar = IntArray(relations.size) { relations[it].from },
        relationToStar = IntArray(relations.size) { relations[it].to },
        secondaryMembershipStar = intArrayOf(),
        secondaryMembershipGalaxy = intArrayOf(),
        dustWorldX = FloatArray(dust.size) { dust[it].world.x },
        dustWorldY = FloatArray(dust.size) { dust[it].world.y },
        dustWorldZ = FloatArray(dust.size) { dust[it].world.z },
        dustSizeBuckets = ByteArray(dust.size) { dust[it].sizeBucket.toByte() },
        dustGalaxyIndex = IntArray(dust.size),
        reviewGalaxyCount = snapshot.reviewGalaxies.size,
        galaxyDepthBias = floatArrayOf(0f),
        galaxyMorphology = byteArrayOf(GalaxyMorphologyCode.SPIRAL),
        galaxyFlags = intArrayOf(0),
        starDepthBias = FloatArray(stars.size),
        dustDepthBias = FloatArray(dust.size),
        starCoreScore = FloatArray(stars.size) { stars[it].coreScore },
        starWarmth = FloatArray(stars.size) { stars[it].warmth },
        starSharpness = FloatArray(stars.size) { stars[it].sharpness },
        starGlowRatio = FloatArray(stars.size) { stars[it].glowRatio },
        starAccretionThickness = FloatArray(stars.size) { stars[it].accretionThickness },
        starLifecycle = ByteArray(stars.size) { stars[it].lifecycle },
        relationWeight = FloatArray(relations.size) { relations[it].weight },
        relationFlags = IntArray(relations.size) { relations[it].flags },
        companionOwnerStar = IntArray(companions.size) { companions[it].starIndex },
        companionColorBuckets = ByteArray(companions.size) { companions[it].colorBucket },
        companionOffsetX = FloatArray(companions.size) { companions[it].offsetX },
        companionOffsetY = FloatArray(companions.size) { companions[it].offsetY },
        companionGalaxyNames = Array(companions.size) { companions[it].galaxyName },
    )
}

private fun starPairKey(
    left: String,
    right: String,
): String = if (left < right) "$left\u001f$right" else "$right\u001f$left"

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
    val depthBias: Float,
    val coreScore: Float = 0f,
    val warmth: Float = 0f,
    val sharpness: Float = 1f,
    val glowRatio: Float = 1f,
    val accretionThickness: Float = 0f,
    val lifecycle: Byte = StarLifecycleCode.ACTIVE,
)

private data class RelationBuild(
    val from: Int,
    val to: Int,
    val weight: Float,
    val flags: Int,
)

private data class CompanionBuild(
    val starIndex: Int,
    val colorBucket: Byte,
    val offsetX: Float,
    val offsetY: Float,
    val galaxyName: String,
)

private data class DustBuild(
    val world: WorldPoint,
    val sizeBucket: Int,
    val galaxyIndex: Int,
    val depthBias: Float,
)

private data class BridgeBuild(
    val candidate: TidalBridgeCandidate,
    val fromGalaxy: Int,
    val toGalaxy: Int,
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
    depthBias: Float,
    alphaScale: Float,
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
            val jitterKey = galaxy.id + "" + atom.id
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
        alpha = (legacyStarAlpha(atom) * alphaScale).coerceIn(.12f, .98f),
        colorBucket = galaxyColorBucket(galaxy.colorKey, galaxy.id),
        flags = flags,
        galaxyIndex = galaxyIndex,
        depthBias = depthBias,
    )
}

private fun buildDriftingStar(
    atom: MemoryAtom,
    index: Int,
    count: Int,
    affinityGalaxy: UniverseGalaxy? = null,
    affinityOrigin: WorldPoint? = null,
    affinityExtent: Float = 0f,
    depthBias: Float = 0f,
    reviewOnly: Boolean = false,
): StarBuild {
    val world =
        if (affinityGalaxy != null && affinityOrigin != null) {
            val angle = hash01(atom.id, 0x24A9B55D) * PI.toFloat() * 2f
            val radius =
                affinityExtent *
                    (1.18f + hash01(atom.id, 0x6D5A56A9) * .26f)
            galaxyLocalToWorld(
                galaxyId = affinityGalaxy.id,
                origin = affinityOrigin,
                localX = cos(angle) * radius,
                localY = hashSigned(atom.id, 0x37F4A7C1) * affinityExtent * .11f,
                localZ = sin(angle) * radius,
            )
        } else {
            val base = if (count <= 1) 0f else index.toFloat() / count.toFloat()
            val angle = base * PI.toFloat() * 2f + hashSigned(atom.id, 0x24A9B55D) * .20f
            val radius = .94f + hashSigned(atom.id, 0x6D5A56A9) * .07f
            WorldPoint(
                x = cos(angle) * radius,
                y = hashSigned(atom.id, 0x37F4A7C1) * .16f,
                z = sin(angle) * radius,
            )
        }
    var flags = SceneStarFlags.DRIFTING
    if (atom.pinned) flags = flags or SceneStarFlags.PINNED
    if (reviewOnly) flags = flags or SceneStarFlags.REVIEW_ONLY
    return StarBuild(
        atom = atom,
        world = world,
        baseRadius = legacyStarRadius(atom, core = false) * .82f,
        alpha = legacyStarAlpha(atom),
        colorBucket = COLOR_BUCKET_ACCENT,
        flags = flags,
        galaxyIndex = -1,
        depthBias = depthBias,
    )
}

private fun buildRelationNeighbors(atoms: List<MemoryAtom>): Map<String, Set<String>> {
    val known = atoms.map(MemoryAtom::id).toHashSet()
    val result = linkedMapOf<String, MutableSet<String>>()
    atoms.forEach { atom ->
        atom.relations.forEach { relatedId ->
            if (relatedId !in known || relatedId == atom.id) return@forEach
            result.getOrPut(atom.id) { linkedSetOf() } += relatedId
            result.getOrPut(relatedId) { linkedSetOf() } += atom.id
        }
    }
    return result
}

private fun strongestAffinityGalaxyIndex(
    atomId: String,
    relationNeighbors: Map<String, Set<String>>,
    snapshot: UniverseSnapshot,
    galaxyIndexById: Map<String, Int>,
): Int {
    val counts = linkedMapOf<String, Int>()
    relationNeighbors[atomId].orEmpty().forEach { neighborId ->
        snapshot.activeMembershipsByAtom[neighborId].orEmpty().forEach { membership ->
            counts[membership.galaxyId] = (counts[membership.galaxyId] ?: 0) + 1
        }
    }
    val galaxyId =
        counts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> { it.value }
                    .thenBy { it.key },
            )
            .firstOrNull()
            ?.key
            ?: return -1
    return galaxyIndexById[galaxyId] ?: -1
}

private fun p8InitialGalaxyPoint(galaxyId: String): GalaxyLayoutPoint {
    val ordinal = ((galaxyId.hashCode() xor 0x5A17) and Int.MAX_VALUE) % 4096
    val angle = ordinal.toFloat() * 2.3999631f
    val radius =
        .48f +
            .24f *
            (((galaxyId.hashCode() xor 0x27D4EB2D) and Int.MAX_VALUE).toFloat() /
                Int.MAX_VALUE.toFloat())
    return GalaxyLayoutPoint(
        x = cos(angle) * radius,
        y = sin(angle) * radius,
    )
}

private fun overviewGalaxyScale(
    memberCount: Int,
    maxMemberCount: Int,
): Float {
    if (memberCount <= 0 || maxMemberCount <= 0) return .16f
    val ratio =
        (sqrt(memberCount.toFloat()) / sqrt(maxMemberCount.toFloat()))
            .coerceIn(0f, 1f)
    return .16f + .42f * ratio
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

private const val MAX_DRIFTING_STARS = 300
private const val MAX_ACCRETION_DISKS = 12
private const val MAX_COMPANIONS = 3
private const val NEAR_FIELD_WINDOW_MS = 7L * 24L * 60L * 60L * 1000L
private const val NEAR_FIELD_DEPTH_BIAS = .18f
private const val FAR_FIELD_DEPTH_BIAS = -.16f
