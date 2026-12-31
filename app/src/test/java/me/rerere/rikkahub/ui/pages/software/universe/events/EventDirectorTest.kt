package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventDirectorTest {
    @Test
    fun priorityAndStableTieBreakAreDeterministic() {
        val events = listOf(
            event("ignite", UniverseEventKind.IGNITE, 10L),
            event("born", UniverseEventKind.GALAXY_BORN, 20L),
            event("struct-b", UniverseEventKind.ATOM_MERGE, 30L),
            event("struct-a", UniverseEventKind.GALAXY_SPLIT, 30L),
        )
        val plan = plan(events)

        assertEquals("struct-a", plan.playing?.id)
        assertEquals(listOf("struct-b", "born"), plan.queue.map { it.id })
    }

    @Test
    fun oneAtATimeAndSessionMaxThree() {
        val plan = plan((0 until 8).map { event("e$it", UniverseEventKind.IGNITE, it.toLong()) })

        assertEquals(1, listOfNotNull(plan.playing).size)
        assertEquals(2, plan.queue.size)
        assertEquals(3, listOfNotNull(plan.playing).size + plan.queue.size)
    }

    @Test
    fun twentyUnreadStillSchedulesOnlyThree() {
        val plan = plan((0 until 20).map { event("e$it", UniverseEventKind.COMET, it.toLong()) })

        assertEquals(3, listOfNotNull(plan.playing).size + plan.queue.size)
        assertEquals(20, plan.recent.size)
        assertEquals(17, plan.staticMarkers.size)
    }

    @Test
    fun twentyMixedUnreadUsesPriorityAndOnlyThreeAnimationSlots() {
        val kinds = UniverseEventKind.entries
        val events =
            (0 until 20).map { index ->
                event(
                    id = "mixed-" + index,
                    kind = kinds[index % kinds.size],
                    occurredAt = (100 + index).toLong(),
                )
            }
        val plan = plan(events)
        val scheduled = listOfNotNull(plan.playing) + plan.queue

        assertEquals(3, scheduled.size)
        assertTrue(
            scheduled.all {
                it.kind in
                    setOf(
                        UniverseEventKind.GALAXY_MERGE.name,
                        UniverseEventKind.GALAXY_SPLIT.name,
                        UniverseEventKind.GALAXY_UNMERGE.name,
                        UniverseEventKind.GALAXY_UNSPLIT.name,
                        UniverseEventKind.ATOM_MERGE.name,
                        UniverseEventKind.ATOM_SPLIT.name,
                    )
            }
        )
        assertEquals(20, plan.recent.size)
    }

    @Test
    fun staticPresentationCapsIgniteAndFlareWithoutRemovingRecentHistory() {
        val ignites =
            (0 until 9).map { index ->
                event("ignite-" + index, UniverseEventKind.IGNITE, index.toLong())
            }
        val flares =
            (0 until 5).map { index ->
                event("flare-" + index, UniverseEventKind.FLARE, (20 + index).toLong())
            }
        val all = ignites + flares
        val plan =
            plan(
                events = all,
                now = DAY_MS / 2L,
                reducedMotion = true,
                galaxyByAtomId = flares.associate { it.subjectId to "g" },
            )

        assertEquals(6, plan.staticMarkers.count { it.kind == UniverseEventKind.IGNITE.name })
        assertEquals(3, plan.staticMarkers.count { it.kind == UniverseEventKind.FLARE.name })
        assertEquals(all.size, plan.recent.size)
    }

    @Test
    fun sevenDayExpiryMarksSeenAndDoesNotAnimate() {
        val now = 10L * DAY_MS
        val old = event("old", UniverseEventKind.COMET, now - 7L * DAY_MS - 1L)
        val plan = plan(listOf(old), now = now)

        assertNull(plan.playing)
        assertTrue(plan.queue.isEmpty())
        assertEquals(listOf("old"), plan.markSeenNow)
        assertEquals(listOf("old"), plan.staticMarkers.map { it.id })
    }

    @Test
    fun igniteStaticMarkerDisappearsAfterTwentyFourHours() {
        val now = 6L * DAY_MS
        val oldIgnite = event("ignite", UniverseEventKind.IGNITE, now - DAY_MS - 1L, seenAt = now - DAY_MS)
        val plan = plan(listOf(oldIgnite), now = now)

        assertTrue(plan.staticMarkers.isEmpty())
        assertEquals(listOf("ignite"), plan.recent.map { it.id })
    }

    @Test
    fun invisibleSubjectWaitsUntilItBecomesVisible() {
        val comet = event("comet", UniverseEventKind.COMET, 10L, subjectId = "hidden")
        val hidden = plan(listOf(comet), visibleAtomIds = setOf("other"))
        val visible = plan(listOf(comet), visibleAtomIds = setOf("hidden"))

        assertNull(hidden.playing)
        assertEquals("comet", visible.playing?.id)
    }

    @Test
    fun reviewOrArchivedStructuralSubjectNeverAppearsOnMainMap() {
        val structural =
            event("merge", UniverseEventKind.GALAXY_MERGE, 10L, subjectId = "review")
                .copy(subjectKind = "GALAXY")
        val plan =
            plan(
                events = listOf(structural),
                visibleAtomIds = setOf("review"),
                blockedStructuralGalaxyIds = setOf("review"),
            )

        assertNull(plan.playing)
        assertTrue(plan.queue.isEmpty())
        assertTrue(plan.staticMarkers.isEmpty())
        assertEquals(listOf("merge"), plan.recent.map { it.id })
    }

    @Test
    fun reducedMotionHasMarkersAndNoAnimation() {
        val plan = plan(listOf(event("e", UniverseEventKind.COMET, 1L)), reducedMotion = true)

        assertNull(plan.playing)
        assertTrue(plan.queue.isEmpty())
        assertEquals(listOf("e"), plan.staticMarkers.map { it.id })
    }

    @Test
    fun eventsDisabledKeepsRecentListOnly() {
        val plan = plan(listOf(event("e", UniverseEventKind.COMET, 1L)), eventsEnabled = false)

        assertNull(plan.playing)
        assertTrue(plan.queue.isEmpty())
        assertTrue(plan.staticMarkers.isEmpty())
        assertEquals(listOf("e"), plan.recent.map { it.id })
    }

    @Test
    fun seenEventsNeverReplay() {
        val plan = plan(listOf(event("seen", UniverseEventKind.COMET, 1L, seenAt = 2L)))

        assertNull(plan.playing)
        assertTrue(plan.queue.isEmpty())
        assertEquals(listOf("seen"), plan.staticMarkers.map { it.id })
    }

    @Test
    fun replayIsExplicitVisibleAndRespectsMotionSettings() {
        val seen = event("real", UniverseEventKind.COMET, 1L, seenAt = 2L)
        val events = listOf(seen)
        val director = plan(events, playedEventIds = setOf("a", "b", "c"))
        assertNull(director.playing)
        assertTrue(director.markSeenNow.isEmpty())
        assertEquals(listOf(seen), director.replayable)
        assertTrue(plan(events, visibleAtomIds = emptySet()).replayable.isEmpty())
        assertTrue(plan(events, eventsEnabled = false).replayable.isEmpty())
        assertTrue(plan(events, reducedMotion = true).replayable.isEmpty())
    }

    @Test
    fun sessionPlayedIdsConsumeQuota() {
        val events = (0 until 5).map { event("e$it", UniverseEventKind.IGNITE, it.toLong()) }
        val plan = plan(events, playedEventIds = setOf("e0", "e1"))

        assertEquals(1, listOfNotNull(plan.playing).size + plan.queue.size)
    }

    @Test
    fun starburstAndAtomSplitEachAnimateAtMostOncePerSession() {
        val events = listOf(
            event("burst-a", UniverseEventKind.STARBURST, 1L),
            event("burst-b", UniverseEventKind.STARBURST, 2L),
            event("split-a", UniverseEventKind.ATOM_SPLIT, 3L),
            event("split-b", UniverseEventKind.ATOM_SPLIT, 4L),
            event("ignite", UniverseEventKind.IGNITE, 5L),
        )
        val plan = plan(events)
        val scheduled = listOfNotNull(plan.playing) + plan.queue

        assertEquals(1, scheduled.count { it.kind == UniverseEventKind.STARBURST.name })
        assertEquals(1, scheduled.count { it.kind == UniverseEventKind.ATOM_SPLIT.name })
    }

    @Test
    fun exactPaintFrameSkipsUnrenderablePriorityWithoutSpendingHistoryOrQuota() {
        val bad = event("bad-lens", UniverseEventKind.LENS, 10L)
        val valid = event("visible-flare", UniverseEventKind.FLARE, 11L)
        val input = EventDirectorInput(
            events = listOf(bad, valid),
            visibleAtomIds = setOf(bad.subjectId, valid.subjectId),
            visibleGalaxyIds = emptySet(),
            now = 20L,
            reducedMotion = false,
            eventsEnabled = true,
            playedEventIds = emptySet(),
            renderedMarkerIds = setOf(bad.id, valid.id),
            renderableEventIds = setOf(valid.id),
        )
        val plan = EventDirector.plan(input)
        assertEquals(valid.id, plan.playing?.id)
        assertEquals(listOf(bad.id), plan.staticMarkers.map { it.id })
        assertTrue(plan.markSeenNow.isEmpty())
        assertEquals(2, plan.recent.size)
        assertNull(EventDirector.plan(input.copy(renderableEventIds = emptySet())).playing)
        assertNull(EventDirector.plan(input.copy(reducedMotion = true)).playing)
        assertNull(EventDirector.plan(input.copy(playedEventIds = setOf(valid.id))).playing)
    }

    private fun plan(
        events: List<UniverseEvent>,
        now: Long = 6L * DAY_MS,
        visibleAtomIds: Set<String> = events.map { it.subjectId }.toSet(),
        reducedMotion: Boolean = false,
        eventsEnabled: Boolean = true,
        playedEventIds: Set<String> = emptySet(),
        blockedStructuralGalaxyIds: Set<String> = emptySet(),
        galaxyByAtomId: Map<String, String> = emptyMap(),
    ) = EventDirector.plan(
        EventDirectorInput(
            events = events,
            visibleAtomIds = visibleAtomIds,
            visibleGalaxyIds = visibleAtomIds,
            now = now,
            reducedMotion = reducedMotion,
            eventsEnabled = eventsEnabled,
            playedEventIds = playedEventIds,
            blockedStructuralGalaxyIds = blockedStructuralGalaxyIds,
            galaxyByAtomId = galaxyByAtomId,
        )
    )

    private fun event(
        id: String,
        kind: UniverseEventKind,
        occurredAt: Long,
        subjectId: String = id,
        seenAt: Long? = null,
    ) = UniverseEvent(
        id = id,
        kind = kind.name,
        subjectKind = "ATOM",
        subjectId = subjectId,
        relatedIdsJson = "[]",
        occurredAt = occurredAt,
        sourceKind = "ATOM",
        sourceId = subjectId,
        intensity = 0.5,
        payloadJson = "{}",
        seenAt = seenAt,
    )

    private companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
