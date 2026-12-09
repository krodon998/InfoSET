package me.rerere.rikkahub.data.memory.universe.events

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EventProjectorP6Test {
    @Test
    fun cometRequiresDormantRealRecallAndUsesSevenDayPerAtomCooldown() {
        val first =
            recall(
                traceId = "trace-1",
                atomId = "a",
                createdAt = BASE,
                state = "DORMANT",
                mode = "ACTIVE_RECALL",
            )
        val tooSoon = first.copy(traceId = "trace-2", createdAt = BASE + DAY)
        val cooling = first.copy(traceId = "trace-cooling", atomId = "cool", stateAtSelection = "COOLING")
        val inspector =
            first.copy(
                traceId = "trace-inspector",
                atomId = "inspect",
                destination = "RECALL_INSPECTOR",
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + 2 * DAY,
                    recalls = listOf(first, first, tooSoon, cooling, inspector),
                )
            ).filter { it.kind == UniverseEventKind.COMET }

        assertEquals(1, events.size)
        assertEquals("comet:trace-1:a", events.single().id)
        assertEquals("TRACE", events.single().sourceKind)
        assertEquals("trace-1", events.single().sourceId)
    }

    @Test
    fun flareUsesRecent72HoursAgainstPrior60DayWeeklyAverage() {
        val recent =
            (0 until 4).map { index ->
                recall(
                    traceId = "recent-$index",
                    atomId = "flare",
                    createdAt = NOW - index * HOUR,
                    state = "ACTIVE",
                    lexical = 1.0,
                )
            }
        val baseline =
            (0 until 10).map { index ->
                recall(
                    traceId = "base-$index",
                    atomId = "flare",
                    createdAt = NOW - 4 * DAY - index * 4 * DAY,
                    state = "ACTIVE",
                    lexical = 1.0,
                )
            }

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = NOW,
                    recalls = baseline + recent,
                )
            ).filter { it.kind == UniverseEventKind.FLARE }

        assertEquals(1, events.size)
        assertEquals("flare:flare:${NOW / (72 * HOUR)}", events.single().id)

        val tooLow =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = NOW,
                    recalls = baseline + recent.take(3),
                )
            )
        assertTrue(tooLow.none { it.kind == UniverseEventKind.FLARE })
    }

    @Test
    fun lensRequiresRelationOnlyCandidateRealRelationAndUnpinnedTarget() {
        val a = atom("a", relations = listOf("b"))
        val b = atom("b")
        val lensRows =
            listOf(
                recall(
                    traceId = "lens-trace",
                    atomId = "a",
                    createdAt = BASE,
                    state = "ACTIVE",
                    lexical = 0.0,
                    relation = 0.8,
                ),
                recall(
                    traceId = "lens-trace",
                    atomId = "b",
                    createdAt = BASE,
                    state = "ACTIVE",
                    lexical = 0.9,
                    relation = 0.0,
                ),
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE,
                    atoms = listOf(a, b),
                    recalls = lensRows + lensRows,
                )
            ).filter { it.kind == UniverseEventKind.LENS }

        assertEquals(1, events.size)
        assertEquals("lens:lens-trace:a", events.single().id)
        assertEquals(listOf("b"), events.single().relatedIds)

        val noRelation =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE,
                    atoms = listOf(a.copy(relations = emptyList()), b),
                    recalls = lensRows,
                )
            )
        assertTrue(noRelation.none { it.kind == UniverseEventKind.LENS })

        val pinned =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE,
                    atoms = listOf(a.copy(pinned = true), b),
                    recalls = lensRows,
                )
            )
        assertTrue(pinned.none { it.kind == UniverseEventKind.LENS })
    }

    @Test
    fun lensPairIsLimitedToOncePer24Hours() {
        val atoms = listOf(atom("a", relations = listOf("b")), atom("b"))
        val first =
            listOf(
                recall("t1", "a", BASE, "ACTIVE", lexical = 0.0, relation = 0.7),
                recall("t1", "b", BASE, "ACTIVE", lexical = 1.0),
            )
        val second =
            listOf(
                recall("t2", "a", BASE + HOUR, "ACTIVE", lexical = 0.0, relation = 0.9),
                recall("t2", "b", BASE + HOUR, "ACTIVE", lexical = 1.0),
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + HOUR,
                    atoms = atoms,
                    recalls = first + second,
                )
            ).filter { it.kind == UniverseEventKind.LENS }

        assertEquals(listOf("lens:t1:a"), events.map { it.id })
    }

    @Test
    fun r9InspectorHistoryCannotProduceCometLensOrFlareWhileEquivalentRealRecallCan() {
        val a = atom("a", relations = listOf("b"))
        val b = atom("b")
        val inspectorRows =
            listOf(
                recall(
                    "inspect-comet",
                    "a",
                    NOW - HOUR,
                    "DORMANT",
                    destination = "RECALL_INSPECTOR",
                ),
                recall(
                    "inspect-lens",
                    "a",
                    NOW - HOUR,
                    "ACTIVE",
                    destination = "RECALL_INSPECTOR",
                    lexical = 0.0,
                    relation = 0.8,
                ),
                recall(
                    "inspect-lens",
                    "b",
                    NOW - HOUR,
                    "ACTIVE",
                    destination = "RECALL_INSPECTOR",
                    lexical = 1.0,
                ),
            ) +
                (0 until 4).map {
                    recall(
                        "inspect-flare-$it",
                        "b",
                        NOW - it * HOUR,
                        "ACTIVE",
                        destination = "RECALL_INSPECTOR",
                        lexical = 1.0,
                    )
                }

        val inspectorEvents =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = NOW,
                    atoms = listOf(a, b),
                    recalls = inspectorRows,
                )
            )
        assertTrue(
            inspectorEvents.none {
                it.kind in setOf(UniverseEventKind.COMET, UniverseEventKind.LENS, UniverseEventKind.FLARE)
            }
        )

        val realRows =
            listOf(
                recall("real-comet", "a", NOW - HOUR, "DORMANT"),
                recall("real-lens", "a", NOW - HOUR, "ACTIVE", lexical = 0.0, relation = 0.8),
                recall("real-lens", "b", NOW - HOUR, "ACTIVE", lexical = 1.0),
            ) +
                (0 until 4).map {
                    recall("real-flare-$it", "b", NOW - it * HOUR, "ACTIVE", lexical = 1.0)
                }
        val realEvents =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = NOW,
                    atoms = listOf(a, b),
                    recalls = realRows,
                )
            )
        assertEquals(1, realEvents.count { it.kind == UniverseEventKind.COMET })
        assertEquals(1, realEvents.count { it.kind == UniverseEventKind.LENS })
        assertEquals(1, realEvents.count { it.kind == UniverseEventKind.FLARE })
    }

    @Test
    fun mergeSplitAndUndoProjectDeterministicallyWithoutReplayingUndoneForwardEvent() {
        val merge =
            galaxyChange(
                id = "merge-1",
                kind = "MERGE",
                before =
                    EventGalaxySnapshot(
                        galaxies = listOf(galaxy("source", "ACTIVE"), galaxy("target", "ACTIVE")),
                    ),
                after =
                    EventGalaxySnapshot(
                        galaxies =
                            listOf(
                                galaxy("source", "MERGED", redirect = "target"),
                                galaxy("target", "ACTIVE"),
                            ),
                    ),
                affected = 6,
            )
        val mergeOnly =
            EventProjector.project(EventProjectorInput(LIBRARY, BASE, changes = listOf(merge, merge)))
        assertEquals(listOf("merge:merge-1"), mergeOnly.filter { it.kind == UniverseEventKind.GALAXY_MERGE }.map { it.id })

        val undoMerge =
            galaxyChange(
                id = "undo-merge",
                kind = "UNDO",
                before = merge.after,
                after = merge.before,
                galaxyIds = listOf("source", "target"),
                undoOfChangeId = merge.id,
                undoOfKind = "MERGE",
            )
        val undoneMerge =
            EventProjector.project(EventProjectorInput(LIBRARY, BASE + HOUR, changes = listOf(merge, undoMerge)))
        assertTrue(undoneMerge.none { it.kind == UniverseEventKind.GALAXY_MERGE })
        assertEquals(
            listOf("unmerge:undo-merge"),
            undoneMerge.filter { it.kind == UniverseEventKind.GALAXY_UNMERGE }.map { it.id },
        )

        val split =
            galaxyChange(
                id = "split-1",
                kind = "SPLIT",
                before = EventGalaxySnapshot(galaxies = listOf(galaxy("parent", "ACTIVE"))),
                after =
                    EventGalaxySnapshot(
                        galaxies =
                            listOf(
                                galaxy("parent", "SPLIT"),
                                galaxy("child-a", "ACTIVE"),
                                galaxy("child-b", "ACTIVE"),
                            ),
                    ),
                affected = 5,
            )
        val splitOnly =
            EventProjector.project(EventProjectorInput(LIBRARY, BASE, changes = listOf(split, split)))
        assertEquals(listOf("split:split-1"), splitOnly.filter { it.kind == UniverseEventKind.GALAXY_SPLIT }.map { it.id })

        val undoSplit =
            galaxyChange(
                id = "undo-split",
                kind = "UNDO",
                before = split.after,
                after =
                    EventGalaxySnapshot(
                        galaxies =
                            listOf(
                                galaxy("parent", "ACTIVE"),
                                galaxy("child-a", "ARCHIVED"),
                                galaxy("child-b", "ARCHIVED"),
                            ),
                    ),
                galaxyIds = listOf("parent", "child-a", "child-b"),
                undoOfChangeId = split.id,
                undoOfKind = "SPLIT",
            )
        val undoneSplit =
            EventProjector.project(EventProjectorInput(LIBRARY, BASE + HOUR, changes = listOf(split, undoSplit)))
        assertTrue(undoneSplit.none { it.kind == UniverseEventKind.GALAXY_SPLIT })
        assertEquals(
            listOf("unsplit:undo-split"),
            undoneSplit.filter { it.kind == UniverseEventKind.GALAXY_UNSPLIT }.map { it.id },
        )
    }

    @Test
    fun reviewOrArchivedStructuralSourcesDoNotAnimate() {
        val reviewMerge =
            galaxyChange(
                id = "review-merge",
                kind = "MERGE",
                before =
                    EventGalaxySnapshot(
                        galaxies = listOf(galaxy("source", "REVIEW"), galaxy("target", "ACTIVE")),
                    ),
                after =
                    EventGalaxySnapshot(
                        galaxies =
                            listOf(
                                galaxy("source", "MERGED", redirect = "target"),
                                galaxy("target", "ACTIVE"),
                            ),
                    ),
            )
        val archivedSplit =
            galaxyChange(
                id = "archived-split",
                kind = "SPLIT",
                before = EventGalaxySnapshot(galaxies = listOf(galaxy("parent", "ARCHIVED"))),
                after =
                    EventGalaxySnapshot(
                        galaxies = listOf(galaxy("parent", "SPLIT"), galaxy("child", "ACTIVE")),
                    ),
            )

        val events =
            EventProjector.project(
                EventProjectorInput(LIBRARY, BASE, changes = listOf(reviewMerge, archivedSplit))
            )

        assertTrue(
            events.none {
                it.kind in setOf(UniverseEventKind.GALAXY_MERGE, UniverseEventKind.GALAXY_SPLIT)
            }
        )
    }

    @Test
    fun atomMergeAndSplitReadCurrentAuditDetailAndUndoSuppressesOldOperation() {
        val merge =
            audit(
                id = "audit-merge",
                action = "memory_atom_merge",
                target = "target",
                detail = """["donor-a","donor-b"]""",
                at = BASE,
            )
        val split =
            audit(
                id = "audit-split",
                action = "memory_atom_split",
                target = "parent",
                detail = """["child-a","child-b"]""",
                at = BASE + HOUR,
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + HOUR,
                    audits = listOf(merge, merge, split, split),
                )
            )
        assertEquals(
            setOf("atom-merge:audit-merge", "atom-split:audit-split"),
            events
                .filter { it.kind in setOf(UniverseEventKind.ATOM_MERGE, UniverseEventKind.ATOM_SPLIT) }
                .map { it.id }
                .toSet(),
        )

        val undoMerge =
            audit(
                id = "audit-undo-merge",
                action = "memory_atom_undo_merge",
                target = "target",
                detail = merge.id,
                at = BASE + DAY,
            )
        val undoSplit =
            audit(
                id = "audit-undo-split",
                action = "memory_atom_undo_split",
                target = "parent",
                detail = split.id,
                at = BASE + DAY,
            )
        val afterUndo =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE + DAY,
                    audits = listOf(merge, split, undoMerge, undoSplit),
                )
            )
        assertTrue(afterUndo.none { it.kind == UniverseEventKind.ATOM_MERGE })
        assertTrue(afterUndo.none { it.kind == UniverseEventKind.ATOM_SPLIT })
    }

    @Test
    fun anniversaryUsesOccurredDateImportancePinnedOrUsSeedAndLimitsToThree() {
        val now = Instant.parse("2028-12-09T12:00:00Z").toEpochMilli()
        val occurred = Instant.parse("2024-12-09T09:00:00Z").toEpochMilli()
        val atoms =
            listOf(
                atom("high", occurredAt = occurred, importance = 0.95),
                atom("pinned", occurredAt = occurred, pinned = true, importance = 0.1),
                atom("us", occurredAt = occurred, importance = 0.1),
                atom("fourth", occurredAt = occurred, importance = 0.8),
                atom("low", occurredAt = occurred, importance = 0.2),
                atom("same-year", occurredAt = now, importance = 1.0),
            )

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = now,
                    atoms = atoms,
                    currentMemberships = listOf(EventMembershipRef("us", "us-current")),
                    usSeedGalaxyId = "us-current",
                    zoneId = "UTC",
                )
            ).filter { it.kind == UniverseEventKind.ANNIVERSARY }

        assertEquals(3, events.size)
        assertEquals(setOf("high", "fourth", "pinned"), events.map { it.subjectId }.toSet())
        assertTrue(events.none { it.subjectId == "low" || it.subjectId == "same-year" })
        assertTrue(events.all { it.id.endsWith(":2028") })
    }

    @Test
    fun usSeedMembershipQualifiesLowImportanceAnniversary() {
        val now = Instant.parse("2028-12-09T12:00:00Z").toEpochMilli()
        val occurred = Instant.parse("2024-12-09T09:00:00Z").toEpochMilli()
        val usAtom = atom("us-only", occurredAt = occurred, importance = 0.1)

        val events =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = now,
                    atoms = listOf(usAtom),
                    currentMemberships = listOf(EventMembershipRef("us-only", "us-current")),
                    usSeedGalaxyId = "us-current",
                    zoneId = "UTC",
                )
            )

        assertEquals(
            listOf("anniversary:us-only:2028"),
            events.filter { it.kind == UniverseEventKind.ANNIVERSARY }.map { it.id },
        )
    }

    @Test
    fun leapDayAnniversaryOnlyTriggersOnLeapDay() {
        val occurred = Instant.parse("2024-02-29T09:00:00Z").toEpochMilli()
        val leapNow = Instant.parse("2028-02-29T12:00:00Z").toEpochMilli()
        val nonLeapNow = Instant.parse("2027-02-28T12:00:00Z").toEpochMilli()
        val atom = atom("leap", occurredAt = occurred, importance = 1.0)

        val leapEvents =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = leapNow,
                    atoms = listOf(atom),
                    zoneId = "UTC",
                )
            )
        assertTrue(leapEvents.any { it.id == "anniversary:leap:2028" })

        val nonLeapEvents =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = nonLeapNow,
                    atoms = listOf(atom),
                    zoneId = "UTC",
                )
            )
        assertFalse(nonLeapEvents.any { it.kind == UniverseEventKind.ANNIVERSARY })
    }

    @Test
    fun fullInputIsDeterministicUnderDuplicateAndReverseOrdering() {
        val atoms = listOf(atom("a", relations = listOf("b")), atom("b"))
        val recalls =
            listOf(
                recall("t", "a", BASE, "ACTIVE", lexical = 0.0, relation = 0.7),
                recall("t", "b", BASE, "ACTIVE", lexical = 1.0),
            )
        val change =
            galaxyChange(
                id = "merge",
                kind = "MERGE",
                before =
                    EventGalaxySnapshot(
                        galaxies = listOf(galaxy("s", "ACTIVE"), galaxy("t", "ACTIVE")),
                    ),
                after =
                    EventGalaxySnapshot(
                        galaxies = listOf(galaxy("s", "MERGED", "t"), galaxy("t", "ACTIVE")),
                    ),
            )
        val audit =
            audit(
                id = "split",
                action = "memory_atom_split",
                target = "a",
                detail = """["c"]""",
                at = BASE,
            )

        val first =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE,
                    atoms = atoms,
                    recalls = recalls,
                    changes = listOf(change),
                    audits = listOf(audit),
                )
            )
        val second =
            EventProjector.project(
                EventProjectorInput(
                    memoryId = LIBRARY,
                    now = BASE,
                    atoms = (atoms + atoms).reversed(),
                    recalls = (recalls + recalls).reversed(),
                    changes = listOf(change, change),
                    audits = listOf(audit, audit),
                )
            )

        assertEquals(first, second)
        assertEquals(first.map { it.id }, first.map { it.id }.distinct())
        assertTrue(first.all { it.intensity in 0.0..1.0 })
    }

    private fun recall(
        traceId: String,
        atomId: String,
        createdAt: Long,
        state: String,
        destination: String = "CHAT",
        mode: String = "ACTIVE_RECALL",
        lexical: Double = 1.0,
        relation: Double = 0.0,
    ) =
        EventRecallSource(
            traceId = traceId,
            atomId = atomId,
            injected = true,
            lexicalScore = lexical,
            relationScore = relation,
            stateAtSelection = state,
            mode = mode,
            createdAt = createdAt,
            destination = destination,
            query = "fixture query",
        )

    private fun atom(
        id: String,
        relations: List<String> = emptyList(),
        occurredAt: Long? = null,
        importance: Double? = null,
        pinned: Boolean = false,
    ) =
        EventAtomSource(
            id = id,
            memoryId = LIBRARY,
            createdAt = BASE - 10 * DAY,
            occurredAt = occurredAt,
            sourceKind = null,
            sourceRef = null,
            pinned = pinned,
            importance = importance,
            relations = relations,
        )

    private fun galaxy(
        id: String,
        status: String,
        redirect: String? = null,
    ) = EventGalaxyRef(id = id, status = status, redirectToId = redirect)

    private fun galaxyChange(
        id: String,
        kind: String,
        before: EventGalaxySnapshot,
        after: EventGalaxySnapshot,
        affected: Int = 0,
        galaxyIds: List<String> = emptyList(),
        undoOfChangeId: String? = null,
        undoOfKind: String? = null,
    ) =
        EventGalaxyChangeSource(
            id = id,
            kind = kind,
            actorKind = "USER",
            actorId = "hidden",
            reason = "fixture",
            before = before,
            after = after,
            affectedAtomCount = affected,
            createdAt = BASE,
            galaxyIds = galaxyIds,
            undoOfChangeId = undoOfChangeId,
            undoOfKind = undoOfKind,
        )

    private fun audit(
        id: String,
        action: String,
        target: String,
        detail: String,
        at: Long,
    ) =
        EventAtomAuditSource(
            id = id,
            action = action,
            actorId = "assistant",
            executionSource = "CHAT_TOOL",
            sourceRef = LIBRARY,
            targetRef = target,
            result = "SUCCEEDED",
            detail = detail,
            occurredAt = at,
        )

    companion object {
        private const val LIBRARY = "test:p6-events"
        private const val HOUR = 60L * 60 * 1000
        private const val DAY = 24L * HOUR
        private const val BASE = 1_700_000_000_000L
        private const val NOW = BASE + 80 * DAY
    }
}
