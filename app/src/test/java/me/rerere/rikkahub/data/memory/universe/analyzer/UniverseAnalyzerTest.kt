package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.MemoryUniversePolicy
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseAnalyzerTest {
    @Test
    fun oneDaySingleConversationDoesNotProduceBirth() {
        val ids = (0 until 10).map { "once-$it" }
        val atoms =
            ids.map { id ->
                atom(
                    id = id,
                    day = 0,
                    relations = ids.filter { it != id },
                )
            }
        val input =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms = atoms,
                sources = ids.map { SourceAffinityRef(it, SourceAffinityKind.CONVERSATION, "conversation:one") },
            )

        val result =
            UniverseAnalyzer.analyze(
                input = input,
                previousProposals = emptyList(),
                recentChanges = emptyList(),
                policy = MemoryUniversePolicy(),
                now = BASE + 12 * DAY,
            )

        assertTrue(result.proposals.none { it.kind == UniverseProposalKind.BIRTH })
        assertEquals(1, result.nebulae.size)
        assertEquals(1, result.nebulae.single().metrics.distinctDays)
        assertEquals(1, result.nebulae.single().metrics.distinctSources)
    }

    @Test
    fun longRunningThemeNeedsThreeRunsAndSevenObservedDays() {
        val input = longThemeInput()
        val firstNow = BASE + 12 * DAY
        val first =
            UniverseAnalyzer.analyze(input, emptyList(), emptyList(), MemoryUniversePolicy(), firstNow)
        assertTrue(first.proposals.none { it.kind == UniverseProposalKind.BIRTH })
        val firstObservation = first.observations.single { it.kind == UniverseProposalKind.BIRTH }

        val secondNow = BASE + 16 * DAY
        val second =
            UniverseAnalyzer.analyze(
                input,
                listOf(firstObservation),
                emptyList(),
                MemoryUniversePolicy(),
                secondNow,
            )
        assertTrue(second.proposals.none { it.kind == UniverseProposalKind.BIRTH })
        assertEquals(2, second.nebulae.single().runsObserved)
        val secondObservation = second.observations.single { it.kind == UniverseProposalKind.BIRTH }

        val thirdNow = BASE + 20 * DAY
        val third =
            UniverseAnalyzer.analyze(
                input,
                listOf(secondObservation),
                emptyList(),
                MemoryUniversePolicy(),
                thirdNow,
            )
        val birth = third.proposals.single { it.kind == UniverseProposalKind.BIRTH }
        assertEquals(3, birth.runsObserved)
        assertTrue(requireNotNull(birth.basis.observedSpanDays) >= 7)
        assertEquals(8, birth.basis.substantiveSize)
        assertTrue(requireNotNull(birth.basis.spanDays) >= 7)
        assertTrue(requireNotNull(birth.basis.distinctSources) >= 2)
    }

    @Test
    fun reviewMembershipIsIgnoredAndItsAtomsRemainDriftingForAnalysis() {
        val original = longThemeInput()
        val review =
            original.copy(
                galaxies =
                    listOf(
                        GalaxyAnalysisSnapshot(
                            id = "review-only",
                            status = "REVIEW",
                            revision = 4,
                            lockLevel = "CONFIRM",
                        )
                    ),
                memberships =
                    original.atoms.mapIndexed { index, atom ->
                        ActiveGalaxyMembership(
                            atomId = atom.id,
                            galaxyId = "review-only",
                            role = if (index == 0) "ANCHOR" else "MEMBER",
                        )
                    },
            )
        val first = UniverseAnalyzer.analyze(review, emptyList(), emptyList(), MemoryUniversePolicy(), BASE + 12 * DAY)
        val second =
            UniverseAnalyzer.analyze(
                review,
                listOf(first.observations.single { it.kind == UniverseProposalKind.BIRTH }),
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 16 * DAY,
            )
        val third =
            UniverseAnalyzer.analyze(
                review,
                listOf(second.observations.single { it.kind == UniverseProposalKind.BIRTH }),
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 20 * DAY,
            )

        assertEquals(0, third.metrics.activeGalaxyCount)
        val birth = third.proposals.single { it.kind == UniverseProposalKind.BIRTH }
        assertTrue(birth.payload.expectedRevisions.isEmpty())
        assertTrue("review-only" !in birth.payload.sourceIds)
    }

    @Test
    fun inspectorCoRecallIsDefensivelyExcludedAndAnalysisIsDeterministic() {
        val a = atom("r9-a", 0)
        val b = atom("r9-b", 1)
        val inspectorOnly =
            UniverseAnalysisInput(
                memoryId = LIBRARY,
                atoms = listOf(a, b),
                coRecall =
                    listOf(
                        RecallCoOccurrence(
                            atomA = a.id,
                            atomB = b.id,
                            count = 50,
                            destination = "RECALL_INSPECTOR",
                        )
                    ),
            )
        val r9 =
            UniverseAnalyzer.analyze(
                inspectorOnly,
                emptyList(),
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 20 * DAY,
            )
        assertEquals(0, r9.metrics.edgeCount)

        val input = longThemeInput()
        val seed = UniverseAnalyzer.analyze(input, emptyList(), emptyList(), MemoryUniversePolicy(), BASE + 12 * DAY)
        val second =
            UniverseAnalyzer.analyze(
                input,
                listOf(seed.nebulae.single().asObservation()),
                emptyList(),
                MemoryUniversePolicy(),
                BASE + 16 * DAY,
            )
        val previous = listOf(second.nebulae.single().asObservation())
        val now = BASE + 20 * DAY
        val first = UniverseAnalyzer.analyze(input, previous, emptyList(), MemoryUniversePolicy(), now)
        val reversed =
            input.copy(
                atoms = input.atoms.reversed(),
                sources = input.sources.reversed(),
                memberships = input.memberships.reversed(),
                galaxies = input.galaxies.reversed(),
                coRecall = input.coRecall.reversed(),
            )
        val again = UniverseAnalyzer.analyze(reversed, previous, emptyList(), MemoryUniversePolicy(), now)

        assertEquals(first, again)
        assertEquals(
            first.proposals.map { it.kind to it.fingerprint },
            again.proposals.map { it.kind to it.fingerprint },
        )
    }


    @Test
    fun calibrationSafeDryRunFixtureProducesOnlySyntheticMetrics() {
        val input = longThemeInput().copy(memoryId = "test:p5-calibration")
        val now = BASE + 20 * DAY
        val previous =
            PreviousProposalSnapshot(
                kind = UniverseProposalKind.BIRTH,
                fingerprint = "calibration-observation",
                status = "OBSERVING",
                memberIds = input.atoms.mapTo(linkedSetOf()) { it.id },
                runsObserved = 2,
                firstSeenAt = now - 8 * DAY,
                lastSeenAt = now - DAY,
            )
        val started = System.nanoTime()
        val result =
            UniverseAnalyzer.analyze(
                input = input,
                previousProposals = listOf(previous),
                recentChanges = emptyList(),
                policy = MemoryUniversePolicy(),
                now = now,
            )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        val birth = result.proposals.single { it.kind == UniverseProposalKind.BIRTH }

        println(
            "P5_DRYRUN_MS=$elapsedMs atoms=${result.metrics.atomCount} " +
                "clusters=${result.metrics.clusterCount} proposals=${result.metrics.proposalCount}"
        )
        assertEquals(8, result.metrics.atomCount)
        assertEquals(1, result.metrics.clusterCount)
        assertEquals(1, result.metrics.proposalCount)
        assertEquals(8, birth.basis.substantiveSize)
        assertEquals(1.0, requireNotNull(birth.basis.cohesion), 0.0)
        assertEquals(8, birth.basis.distinctDays)
        assertEquals(4, birth.basis.distinctSources)
        assertEquals(0.0, requireNotNull(birth.basis.maxOverlap), 0.0)
        assertEquals(3, birth.runsObserved)
    }

    private fun longThemeInput(): UniverseAnalysisInput {
        val ids = (0 until 8).map { "theme-$it" }
        val days = listOf(0, 1, 3, 5, 7, 9, 10, 11)
        return UniverseAnalysisInput(
            memoryId = LIBRARY,
            atoms =
                ids.mapIndexed { index, id ->
                    atom(
                        id = id,
                        day = days[index],
                        relations = ids.filter { it != id },
                    )
                },
            sources =
                ids.mapIndexed { index, id ->
                    SourceAffinityRef(
                        atomId = id,
                        kind = SourceAffinityKind.CONVERSATION,
                        sourceId = "conversation:" + (index % 4),
                    )
                },
        )
    }

    private fun AnalyzerNebula.asObservation() =
        PreviousProposalSnapshot(
            kind = UniverseProposalKind.BIRTH,
            fingerprint = fingerprint,
            status = "OBSERVING",
            memberIds = memberIds.toSet(),
            runsObserved = runsObserved,
            firstSeenAt = firstSeenAt,
            lastSeenAt = lastSeenAt,
        )

    private fun atom(
        id: String,
        day: Int,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "这是长期主题形成测试中的实质记忆正文$id",
            occurredAt = BASE + day * DAY,
            people = listOf("隐", "Aire"),
            topic = "长期主题",
            tags = listOf("长期主题"),
            relations = relations,
            confidence = 0.8,
            createdAt = BASE + day * DAY,
            updatedAt = BASE + day * DAY,
        )

    companion object {
        private const val LIBRARY = "test:p5-analyzer"
        private const val DAY = 24L * 60 * 60 * 1000
        private const val BASE = 1_700_000_000_000L
    }
}
