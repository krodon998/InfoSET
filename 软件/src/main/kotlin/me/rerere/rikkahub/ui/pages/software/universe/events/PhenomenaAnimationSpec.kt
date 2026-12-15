package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent

object PhenomenaAnimationSpec {
    fun durationMillis(event: UniverseEvent): Long =
        when (runCatching { UniverseEventKind.valueOf(event.kind) }.getOrNull()) {
            UniverseEventKind.IGNITE -> 900L
            UniverseEventKind.STARBURST -> 1_100L
            UniverseEventKind.GALAXY_BORN -> 1_200L
            UniverseEventKind.CAPTURE -> 1_100L
            UniverseEventKind.COMET -> 1_200L
            UniverseEventKind.FLARE -> 800L
            UniverseEventKind.LENS -> 1_000L
            UniverseEventKind.GALAXY_MERGE -> 1_400L
            UniverseEventKind.GALAXY_SPLIT,
            UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_UNSPLIT -> 1_200L
            UniverseEventKind.ATOM_SPLIT,
            UniverseEventKind.ATOM_MERGE -> 1_100L
            UniverseEventKind.ANNIVERSARY -> 2_000L
            null -> 1_000L
        }
}
