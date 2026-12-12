package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class PhenomenaAnimationSpecTest {
    @Test
    fun frontSevenUseDeterministicDurations() {
        val expected =
            mapOf(
                UniverseEventKind.IGNITE to 900L,
                UniverseEventKind.STARBURST to 1_100L,
                UniverseEventKind.GALAXY_BORN to 1_200L,
                UniverseEventKind.CAPTURE to 1_100L,
                UniverseEventKind.COMET to 1_200L,
                UniverseEventKind.FLARE to 800L,
                UniverseEventKind.LENS to 1_000L,
            )

        expected.forEach { (kind, duration) ->
            assertEquals(duration, PhenomenaAnimationSpec.durationMillis(event(kind)))
        }
    }

    @Test
    fun mergeKeepsFourteenHundredMillisecondDesignDuration() {
        assertEquals(1_400L, PhenomenaAnimationSpec.durationMillis(event(UniverseEventKind.GALAXY_MERGE)))
    }

    private fun event(kind: UniverseEventKind) =
        UniverseEvent(
            id = kind.name,
            kind = kind.name,
            subjectKind = "ATOM",
            subjectId = "atom",
            relatedIdsJson = "[]",
            occurredAt = 1L,
            sourceKind = "ATOM",
            sourceId = "atom",
            intensity = .5,
            payloadJson = "{}",
            seenAt = null,
        )
}
