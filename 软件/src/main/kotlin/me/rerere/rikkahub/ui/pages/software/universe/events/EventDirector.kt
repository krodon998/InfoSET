package me.rerere.rikkahub.ui.pages.software.universe.events

import me.rerere.rikkahub.data.memory.universe.events.UniverseEventKind
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseEvent

data class EventDirectorInput(
    val events: List<UniverseEvent>,
    val visibleAtomIds: Set<String>,
    val visibleGalaxyIds: Set<String>,
    val now: Long,
    val reducedMotion: Boolean,
    val eventsEnabled: Boolean,
    val playedEventIds: Set<String>,
    val activeEventId: String? = null,
    val blockedStructuralGalaxyIds: Set<String> = emptySet(),
    val galaxyByAtomId: Map<String, String> = emptyMap(),
    // Production supplies the painter's own marker and full-animation evidence.
    // Null retains direct model-only callers; an empty frame explicitly means none.
    val renderedMarkerIds: Set<String>? = null,
    val renderableEventIds: Set<String>? = null,
)

data class EventDirectorPlan(
    val playing: UniverseEvent?,
    val queue: List<UniverseEvent>,
    val staticMarkers: List<UniverseEvent>,
    val recent: List<UniverseEvent>,
    val markSeenNow: List<String>,
    val replayable: List<UniverseEvent> = emptyList(),
) {
    val hasAnimation: Boolean get() = playing != null
}

object EventDirector {
    fun plan(input: EventDirectorInput): EventDirectorPlan {
        val recent =
            input.events
                .distinctBy { it.id }
                .sortedWith(compareByDescending<UniverseEvent> { it.occurredAt }.thenByDescending { it.id })
        val expiredUnread =
            recent.filter { event ->
                event.seenAt == null && input.now - event.occurredAt > EVENT_EXPIRY_MS
            }
        val expiredIds = expiredUnread.map(UniverseEvent::id)

        if (!input.eventsEnabled) {
            return EventDirectorPlan(
                playing = null,
                queue = emptyList(),
                staticMarkers = emptyList(),
                recent = recent,
                markSeenNow = expiredIds,
            )
        }

        val visible =
            recent.filter {
                (input.renderedMarkerIds?.contains(it.id)
                    ?: it.isVisible(input.visibleAtomIds, input.visibleGalaxyIds)) &&
                    it.mainMapEligible(input.blockedStructuralGalaxyIds)
            }
        val staticVisible =
            visible
                .filter { it.staticMarkerEligible(input.now) }
                .limitStaticPresentation(input.galaxyByAtomId)
        if (input.reducedMotion) {
            return EventDirectorPlan(
                playing = null,
                queue = emptyList(),
                staticMarkers = staticVisible,
                recent = recent,
                markSeenNow = expiredIds,
            )
        }

        val remainingQuota = (SESSION_ANIMATION_LIMIT - input.playedEventIds.size).coerceAtLeast(0)
        val playedKinds =
            recent
                .asSequence()
                .filter { it.id in input.playedEventIds }
                .mapNotNull { it.kindOrNull() }
                .groupingBy { it }
                .eachCount()

        val animationCandidates =
            visible
                .asSequence()
                .filter { it.seenAt == null }
                .filter { input.renderableEventIds?.contains(it.id) != false }
                .filter { it.id !in input.playedEventIds }
                .filter { it.id !in expiredIds }
                .mapNotNull { event -> event.kindOrNull()?.let { kind -> kind to event } }
                .filter { (kind, _) -> kind.allowedAfter(playedKinds) }
                .sortedWith(
                    compareBy<Pair<UniverseEventKind, UniverseEvent>>(
                        { priorityOf(it.first) },
                        { it.second.occurredAt },
                        { it.second.id },
                    )
                )
                .map { it.second }
                .toList()

        val active =
            input.activeEventId
                ?.let { activeId -> animationCandidates.firstOrNull { it.id == activeId } }
        val selected = mutableListOf<UniverseEvent>()
        if (remainingQuota > 0 && active != null) selected += active

        val usedKinds = playedKinds.toMutableMap()
        active?.kindOrNull()?.let { kind -> usedKinds[kind] = (usedKinds[kind] ?: 0) + 1 }

        if (remainingQuota > selected.size) {
            animationCandidates.forEach { event ->
                if (selected.size >= remainingQuota) return@forEach
                if (event.id == active?.id) return@forEach
                val kind = event.kindOrNull() ?: return@forEach
                if (!kind.allowedAfter(usedKinds)) return@forEach
                selected += event
                usedKinds[kind] = (usedKinds[kind] ?: 0) + 1
            }
        }

        val playing = if (remainingQuota > 0) active ?: selected.firstOrNull() else null
        val queue = selected.filterNot { it.id == playing?.id }
        val reservedIds = selected.mapTo(hashSetOf()) { it.id }
        val markers = staticVisible.filterNot { it.id in reservedIds }

        return EventDirectorPlan(
            playing = playing,
            queue = queue,
            staticMarkers = markers,
            // An explicit viewing has no effect on the unread queue or its session limits.
            replayable = visible.filter { event ->
                input.renderableEventIds?.let { return@filter event.id in it }
                when (event.kindOrNull()) {
                    UniverseEventKind.STARBURST -> event.relatedAtomIds().any { it in input.visibleAtomIds }
                    UniverseEventKind.COMET, UniverseEventKind.FLARE, UniverseEventKind.IGNITE ->
                        event.subjectId in input.visibleAtomIds
                    else -> true
                }
            },
            recent = recent,
            markSeenNow = expiredIds,
        )
    }

    private fun UniverseEvent.isVisible(
        visibleAtomIds: Set<String>,
        visibleGalaxyIds: Set<String>,
    ): Boolean =
        when (subjectKind.uppercase()) {
            "ATOM" -> subjectId in visibleAtomIds
            "GALAXY" -> subjectId in visibleGalaxyIds
            "SOURCE" -> relatedAtomIds().any { it in visibleAtomIds }
            else -> false
        }

    private fun UniverseEvent.relatedAtomIds(): List<String> {
        val raw = relatedIdsJson.trim()
        if (raw.length < 2 || raw.first() != '[' || raw.last() != ']') return emptyList()
        return raw
            .removePrefix("[")
            .removeSuffix("]")
            .split(',')
            .map { token -> token.trim().removeSurrounding("\"") }
            .filter(String::isNotBlank)
    }

    private fun UniverseEvent.kindOrNull(): UniverseEventKind? =
        runCatching { UniverseEventKind.valueOf(kind) }.getOrNull()

    private fun UniverseEvent.staticMarkerEligible(now: Long): Boolean =
        when (kindOrNull()) {
            UniverseEventKind.IGNITE -> now - occurredAt <= DAY_MS
            else -> true
        }

    private fun List<UniverseEvent>.limitStaticPresentation(
        galaxyByAtomId: Map<String, String>,
    ): List<UniverseEvent> {
        var igniteCount = 0
        val flareCountByGalaxy = mutableMapOf<String, Int>()
        return filter { event ->
            when (event.kindOrNull()) {
                UniverseEventKind.IGNITE -> {
                    val allowed = igniteCount < MAX_IGNITE_MARKERS
                    if (allowed) igniteCount += 1
                    allowed
                }
                UniverseEventKind.FLARE -> {
                    val galaxy = galaxyByAtomId[event.subjectId] ?: return@filter true
                    val count = flareCountByGalaxy[galaxy] ?: 0
                    if (count >= MAX_FLARE_MARKERS_PER_GALAXY) {
                        false
                    } else {
                        flareCountByGalaxy[galaxy] = count + 1
                        true
                    }
                }
                else -> true
            }
        }
    }

    private fun UniverseEvent.mainMapEligible(blockedStructuralGalaxyIds: Set<String>): Boolean {
        val kind = kindOrNull() ?: return false
        if (kind !in STRUCTURAL_KINDS) return true
        if (subjectKind.equals("GALAXY", ignoreCase = true) && subjectId in blockedStructuralGalaxyIds) {
            return false
        }
        return relatedAtomIds().none { it in blockedStructuralGalaxyIds }
    }

    private fun UniverseEventKind.allowedAfter(counts: Map<UniverseEventKind, Int>): Boolean =
        when (this) {
            UniverseEventKind.STARBURST -> (counts[this] ?: 0) < MAX_STARBURST_ANIMATIONS
            UniverseEventKind.ATOM_SPLIT -> (counts[this] ?: 0) < MAX_ATOM_SPLIT_ANIMATIONS
            else -> true
        }

    private fun priorityOf(kind: UniverseEventKind): Int =
        when (kind) {
            UniverseEventKind.GALAXY_MERGE,
            UniverseEventKind.GALAXY_SPLIT,
            UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_UNSPLIT,
            UniverseEventKind.ATOM_MERGE,
            UniverseEventKind.ATOM_SPLIT -> 0
            UniverseEventKind.GALAXY_BORN -> 1
            UniverseEventKind.COMET -> 2
            UniverseEventKind.LENS -> 3
            UniverseEventKind.STARBURST -> 4
            UniverseEventKind.CAPTURE -> 5
            UniverseEventKind.FLARE -> 6
            UniverseEventKind.IGNITE -> 7
            UniverseEventKind.ANNIVERSARY -> 8
        }

    private val STRUCTURAL_KINDS =
        setOf(
            UniverseEventKind.GALAXY_MERGE,
            UniverseEventKind.GALAXY_SPLIT,
            UniverseEventKind.GALAXY_UNMERGE,
            UniverseEventKind.GALAXY_UNSPLIT,
        )

    private const val MAX_IGNITE_MARKERS = 6
    private const val MAX_FLARE_MARKERS_PER_GALAXY = 3
    private const val SESSION_ANIMATION_LIMIT = 3
    private const val MAX_STARBURST_ANIMATIONS = 1
    private const val MAX_ATOM_SPLIT_ANIMATIONS = 1
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val EVENT_EXPIRY_MS = 7L * DAY_MS
}
