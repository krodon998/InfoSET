package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProposalPlannerTest {
    @Test
    fun captureHonorsManualRemovalAndAireRejectionCooldown() {
        val now = BASE + 100 * DAY
        val input = captureInput()
        val first = UniverseAnalyzer.analyze(input, emptyList(), emptyList(), MemoryUniversePolicy(), now)
        val capture = first.proposals.single { it.kind == UniverseProposalKind.CAPTURE }

        val manuallyRemoved =
            UniverseAnalyzer.analyze(
                input,
                emptyList(),
                listOf(
                    RecentStructureChange(
                        kind = "UNASSIGN",
                        actorKind = "USER",
                        galaxyIds = setOf("g1"),
                        memberIds = setOf("drift"),
                        occurredAt = now - DAY,
                    )
                ),
                MemoryUniversePolicy(),
                now,
            )
        assertTrue(manuallyRemoved.proposals.none { it.kind == UniverseProposalKind.CAPTURE })

        val rejected =
            PreviousProposalSnapshot(
                kind = capture.kind,
                fingerprint = capture.fingerprint,
                status = "REJECTED",
                memberIds = capture.basis.memberIds.toSet(),
                targetId = capture.payload.targetId,
                decidedAt = now,
                decidedByActorId = "aire:test",
                firstSeenAt = now,
                lastSeenAt = now,
            )
        val cooling =
            UniverseAnalyzer.analyze(
                input,
                listOf(rejected),
                emptyList(),
                MemoryUniversePolicy(),
                now + 59 * DAY,
            )
        assertTrue(cooling.proposals.none { it.kind == UniverseProposalKind.CAPTURE })

        val afterCooldown =
            UniverseAnalyzer.analyze(
                input,
                listOf(rejected),
                emptyList(),
                MemoryUniversePolicy(),
                now + 61 * DAY,
            )
        assertTrue(afterCooldown.proposals.any { it.kind == UniverseProposalKind.CAPTURE })
    }

    @Test
    fun userRejectedBirthStaysSuppressedUntilMembershipChangesOverHalf() {
        val now = BASE + 100 * DAY
        val original = themeInput("old", 0)
        val observation = birthObservation(original, now)
        val first =
            UniverseAnalyzer.analyze(
                original,
                listOf(observation),
                emptyList(),
                MemoryUniversePolicy(),
                now,
            )
        val birth = first.proposals.single { it.kind == UniverseProposalKind.BIRTH }
        val rejected =
            PreviousProposalSnapshot(
                kind = UniverseProposalKind.BIRTH,
                fingerprint = birth.fingerprint,
                status = "REJECTED",
                memberIds = birth.basis.memberIds.toSet(),
                firstSeenAt = birth.firstSeenAt,
                lastSeenAt = now,
                decidedAt = now - 500 * DAY,
                decidedByActorId = "user:self",
            )
        val same =
            UniverseAnalyzer.analyze(
                original,
                listOf(observation, rejected),
                emptyList(),
                MemoryUniversePolicy(),
                now + 500 * DAY,
            )
        assertTrue(same.proposals.none { it.kind == UniverseProposalKind.BIRTH })

        val replacement = themeInput("new", 30)
        val newObservation = birthObservation(replacement, now + 500 * DAY)
        val changed =
            UniverseAnalyzer.analyze(
                replacement,
                listOf(newObservation, rejected),
                emptyList(),
                MemoryUniversePolicy(),
                now + 500 * DAY,
            )
        assertTrue(changed.proposals.any { it.kind == UniverseProposalKind.BIRTH })
    }

    @Test
    fun mergeManualHoldAndReversalProtectionRequireThirtyDaysAndDoublePersistence() {
        val splitAt = BASE + 100 * DAY
        val day29 = splitAt + 29 * DAY
        val heldInput = mergeInput(manualHoldUntil = splitAt + 30 * DAY)
        val union = setOf("a", "b", "c", "d", "e")
        val previousTwo = mergeObservation(union, runs = 2, firstSeenAt = splitAt - 10 * DAY, lastSeenAt = day29)
        val held =
            UniverseAnalyzer.analyze(
                heldInput,
                listOf(previousTwo),
                emptyList(),
                MemoryUniversePolicy(),
                day29,
            )
        assertTrue(held.proposals.none { it.kind == UniverseProposalKind.MERGE })

        val afterHold = mergeInput(manualHoldUntil = splitAt + 30 * DAY)
        val reverse =
            RecentStructureChange(
                kind = "SPLIT",
                actorKind = "USER",
                galaxyIds = setOf("parent", "g1", "g2"),
                memberIds = setOf("old-1", "old-2", "old-3", "old-4", "old-5"),
                occurredAt = splitAt,
            )
        val justAfterThirty =
            UniverseAnalyzer.analyze(
                afterHold,
                listOf(previousTwo.copy(lastSeenAt = splitAt + 30 * DAY)),
                listOf(reverse),
                MemoryUniversePolicy(),
                splitAt + 30 * DAY + 1,
            )
        assertTrue(justAfterThirty.proposals.none { it.kind == UniverseProposalKind.MERGE })

        val previousFive =
            previousTwo.copy(
                runsObserved = 5,
                firstSeenAt = splitAt - 10 * DAY,
                lastSeenAt = splitAt + 31 * DAY,
            )
        val stable =
            UniverseAnalyzer.analyze(
                afterHold,
                listOf(previousFive),
                listOf(reverse),
                MemoryUniversePolicy(),
                splitAt + 31 * DAY,
            )
        val merge = stable.proposals.single { it.kind == UniverseProposalKind.MERGE }
        assertEquals(6, merge.runsObserved)
        assertEquals("g1", merge.payload.targetId)
        assertEquals(listOf("g2"), merge.payload.sourceIds)
    }

    @Test
    fun mergeHysteresisRequiresCohesionGapAboveSplitThreshold() {
        val members1 = setOf("a", "b", "c", "d")
        val members2 = setOf("a", "b", "c", "e")
        val input =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms = (members1 + members2).mapIndexed { index, id -> atom(id, index) },
                galaxies =
                    listOf(
                        GalaxyAnalysisSnapshot("g1", "ACTIVE", 1),
                        GalaxyAnalysisSnapshot("g2", "ACTIVE", 1),
                    ),
                memberships =
                    members1.map { ActiveGalaxyMembership(it, "g1") } +
                        members2.map { ActiveGalaxyMembership(it, "g2") },
            )
        val lowGraph =
            AffinityGraph(
                atomIds = listOf("a", "b", "c", "d", "e", "outside"),
                neighbors =
                    mapOf(
                        "a" to listOf(n("b", 1.0), n("outside", 5.0)),
                        "b" to listOf(n("a", 1.0), n("outside", 5.0)),
                        "c" to listOf(n("d", 1.0), n("outside", 5.0)),
                        "d" to listOf(n("c", 1.0), n("outside", 5.0)),
                        "e" to listOf(n("a", 1.0), n("outside", 5.0)),
                        "outside" to listOf(n("a", 5.0), n("b", 5.0), n("c", 5.0), n("d", 5.0), n("e", 5.0)),
                    ),
            )
        val previous = listOf(mergeObservation(members1 + members2, 2, BASE, BASE + 8 * DAY))
        val low =
            ProposalPlanner.plan(
                input,
                lowGraph,
                emptyList(),
                previous,
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 8 * DAY,
            )
        assertTrue(low.proposals.none { it.kind == UniverseProposalKind.MERGE })

        val highGraph =
            AffinityGraph(
                atomIds = listOf("a", "b", "c", "d", "e"),
                neighbors =
                    mapOf(
                        "a" to listOf(n("b", 1.0), n("c", 1.0), n("d", 1.0), n("e", 1.0)),
                        "b" to listOf(n("a", 1.0), n("c", 1.0)),
                        "c" to listOf(n("a", 1.0), n("b", 1.0)),
                        "d" to listOf(n("a", 1.0)),
                        "e" to listOf(n("a", 1.0)),
                    ),
            )
        val high =
            ProposalPlanner.plan(
                input,
                highGraph,
                emptyList(),
                previous,
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 8 * DAY,
            )
        assertTrue(high.proposals.any { it.kind == UniverseProposalKind.MERGE })
    }

    @Test
    fun splitRequiresLargeLowCohesionGalaxyAndTwoLocalBirthQualitySubclusters() {
        val groupA = (0 until 20).map { "a%02d".format(it) }
        val groupB = (0 until 20).map { "b%02d".format(it) }
        val members = (groupA + groupB).toSet()
        val outside = (0 until 40).map { "x%02d".format(it) }
        val atoms =
            (groupA + groupB).mapIndexed { index, id ->
                atom(id, index % 12)
            }
        val sources =
            (groupA + groupB).mapIndexed { index, id ->
                SourceAffinityRef(id, SourceAffinityKind.CONVERSATION, "split-conversation:" + (index % 6))
            }
        val neighbors = mutableMapOf<String, MutableList<AffinityNeighbor>>()
        fun connect(left: String, right: String, weight: Double) {
            neighbors.getOrPut(left, ::mutableListOf).add(n(right, weight))
            neighbors.getOrPut(right, ::mutableListOf).add(n(left, weight))
        }
        for (group in listOf(groupA, groupB)) {
            group.forEachIndexed { index, id ->
                connect(id, group[(index + 1) % group.size], 1.0)
                connect(id, group[(index + 2) % group.size], 1.0)
            }
        }
        (groupA + groupB).forEachIndexed { index, id -> connect(id, outside[index], 5.0) }
        val graph =
            AffinityGraph(
                atomIds = (groupA + groupB + outside).sorted(),
                neighbors =
                    (groupA + groupB + outside).associateWith { id ->
                        neighbors[id].orEmpty().sortedBy { it.atomId }
                    },
            )
        val input =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms = atoms,
                galaxies = listOf(GalaxyAnalysisSnapshot("big", "ACTIVE", 9)),
                memberships = members.map { ActiveGalaxyMembership(it, "big") },
                sources = sources,
            )
        val previous =
            PreviousProposalSnapshot(
                kind = UniverseProposalKind.SPLIT,
                fingerprint = "observe-split",
                status = "OBSERVING",
                memberIds = members,
                sourceIds = listOf("big"),
                runsObserved = 2,
                firstSeenAt = BASE,
                lastSeenAt = BASE + 8 * DAY,
            )
        val result =
            ProposalPlanner.plan(
                input,
                graph,
                emptyList(),
                listOf(previous),
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 8 * DAY,
            )

        val split = result.proposals.single { it.kind == UniverseProposalKind.SPLIT }
        assertEquals(2, split.payload.groups.size)
        assertEquals(members, split.payload.groups.flatMap { it.atomIds }.toSet())
        assertTrue(requireNotNull(split.basis.cohesion) <= 0.30)
    }

    @Test
    fun archiveAndFollowAtomIdUseFactsOnly() {
        val now = BASE + 100 * DAY
        val archived =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms =
                    listOf(
                        atom("dead", 0).copy(
                            state = MemoryAtomState.TOMBSTONED,
                            activation = 0.0,
                        )
                    ),
                galaxies = listOf(GalaxyAnalysisSnapshot("g-archive", "ACTIVE", 2)),
                memberships = listOf(ActiveGalaxyMembership("dead", "g-archive", "ANCHOR")),
            )
        val archive =
            UniverseAnalyzer.analyze(
                archived,
                emptyList(),
                emptyList(),
                MemoryUniversePolicy(),
                now,
            ).proposals.single { it.kind == UniverseProposalKind.ARCHIVE }
        assertEquals(listOf("g-archive"), archive.payload.sourceIds)
        assertEquals("true", archive.basis.facts["all_members_tombstoned"])

        val old =
            atom("md_old", 0).copy(
                statement = "长期项目的世界观角色设定与主要关系已经整理完成",
                sourceKind = "MARKDOWN",
                sourceRef = "memory/world.md",
                state = MemoryAtomState.TOMBSTONED,
                activation = 0.0,
            )
        val newer =
            atom("md_new", 1).copy(
                statement = "长期项目世界观的角色设定与主要关系已经整理完成",
                sourceKind = "MARKDOWN",
                sourceRef = "memory/world.md",
            )
        val followInput =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms = listOf(old, newer),
                galaxies = listOf(GalaxyAnalysisSnapshot("g-follow", "ACTIVE", 7)),
                memberships = listOf(ActiveGalaxyMembership(old.id, "g-follow", "ANCHOR")),
            )
        val follow =
            UniverseAnalyzer.analyze(
                followInput,
                emptyList(),
                emptyList(),
                MemoryUniversePolicy(),
                now,
            ).proposals.single { it.kind == UniverseProposalKind.FOLLOW_ATOM_ID }
        assertEquals(old.id, follow.payload.oldAtomId)
        assertEquals(newer.id, follow.payload.newAtomId)
        assertEquals(listOf("g-follow"), follow.payload.sourceIds)
        assertTrue(requireNotNull(follow.basis.similarity) >= MemoryUniversePolicy().analyzer.followAtomMinSimilarity)
    }

    private fun captureInput(): UniverseAnalysisInput {
        val members = listOf("g-a", "g-b", "g-c")
        return UniverseAnalysisInput(
            memoryId = LIBRARY,
            atoms =
                members.mapIndexed { index, id -> atom(id, index) } +
                    atom("drift", 4, relations = listOf("g-a", "g-b")),
            galaxies = listOf(GalaxyAnalysisSnapshot("g1", "ACTIVE", 3)),
            memberships = members.mapIndexed { index, id ->
                ActiveGalaxyMembership(id, "g1", if (index == 0) "ANCHOR" else "MEMBER")
            },
        )
    }

    private fun mergeInput(manualHoldUntil: Long?): UniverseAnalysisInput {
        val ids = listOf("a", "b", "c", "d", "e")
        val atoms = ids.mapIndexed { index, id -> atom(id, index, relations = ids.filter { it != id }) }
        return UniverseAnalysisInput(
            memoryId = LIBRARY,
            atoms = atoms,
            galaxies =
                listOf(
                    GalaxyAnalysisSnapshot("g1", "ACTIVE", 3, manualHoldUntil = manualHoldUntil),
                    GalaxyAnalysisSnapshot("g2", "ACTIVE", 4),
                ),
            memberships =
                listOf("a", "b", "c", "d").map { ActiveGalaxyMembership(it, "g1") } +
                    listOf("a", "b", "c", "e").map { ActiveGalaxyMembership(it, "g2") },
        )
    }

    private fun mergeObservation(
        members: Set<String>,
        runs: Int,
        firstSeenAt: Long,
        lastSeenAt: Long,
    ) =
        PreviousProposalSnapshot(
            kind = UniverseProposalKind.MERGE,
            fingerprint = "merge-observation-$runs",
            status = "OBSERVING",
            memberIds = members,
            sourceIds = listOf("g2"),
            targetId = "g1",
            runsObserved = runs,
            firstSeenAt = firstSeenAt,
            lastSeenAt = lastSeenAt,
        )

    private fun themeInput(prefix: String, dayOffset: Int): UniverseAnalysisInput {
        val ids = (0 until 8).map { "$prefix-$it" }
        val days = listOf(0, 1, 3, 5, 7, 9, 10, 11)
        return UniverseAnalysisInput(
            memoryId = LIBRARY,
            atoms =
                ids.mapIndexed { index, id ->
                    atom(id, dayOffset + days[index], relations = ids.filter { it != id })
                },
            sources =
                ids.mapIndexed { index, id ->
                    SourceAffinityRef(id, SourceAffinityKind.CONVERSATION, "$prefix-conversation:" + (index % 4))
                },
        )
    }

    private fun birthObservation(input: UniverseAnalysisInput, now: Long) =
        PreviousProposalSnapshot(
            kind = UniverseProposalKind.BIRTH,
            fingerprint = "birth-observation:" + input.atoms.first().id,
            status = "OBSERVING",
            memberIds = input.atoms.mapTo(linkedSetOf()) { it.id },
            runsObserved = 2,
            firstSeenAt = now - 8 * DAY,
            lastSeenAt = now - DAY,
        )

    private fun n(atomId: String, weight: Double) =
        AffinityNeighbor(atomId, weight, AffinitySignals(relation = weight))

    private fun atom(
        id: String,
        day: Int,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "这是星系提议规划器测试使用的长期实质记忆$id",
            occurredAt = BASE + day * DAY,
            people = listOf("隐", "Aire"),
            topic = "主题",
            tags = listOf("主题"),
            relations = relations,
            confidence = 0.9,
            createdAt = BASE + day * DAY,
            updatedAt = BASE + day * DAY,
        )

    companion object {
        private const val LIBRARY = "test:p5-proposals"
        private const val DAY = 24L * 60 * 60 * 1000
        private const val BASE = 1_700_000_000_000L
    }
}
