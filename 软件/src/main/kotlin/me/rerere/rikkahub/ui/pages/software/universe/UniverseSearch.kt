package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import java.util.Locale

enum class UniverseSearchKind {
    GALAXY,
    ATOM,
}

data class UniverseSearchResult(
    val kind: UniverseSearchKind,
    val id: String,
    val title: String,
    val subtitle: String?,
    val score: Int,
)

enum class AtomLocateKind {
    FOCUSED_MEMBERSHIP,
    ANCHOR,
    ACTIVE_MEMBERSHIP,
    DRIFTING,
}

data class AtomLocateTarget(
    val atomId: String,
    val galaxyId: String?,
    val kind: AtomLocateKind,
)

object UniverseSearch {
    const val MAX_RESULTS = 20

    fun search(
        snapshot: UniverseSnapshot,
        query: String,
        limit: Int = MAX_RESULTS,
        galaxiesOnly: Boolean = false,
        withinGalaxy: String? = null,
    ): List<UniverseSearchResult> {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank() || limit <= 0) return emptyList()

        val results = ArrayList<UniverseSearchResult>()

        snapshot.activeGalaxies.forEach { galaxy ->
            val name = galaxy.name.lowercase(Locale.ROOT)
            val aliases = snapshot.aliasesByGalaxy[galaxy.id].orEmpty()
            val score =
                maxOf(
                    matchScore(name, normalized, 1_000),
                    aliases.maxOfOrNull { alias ->
                        matchScore(alias.lowercase(Locale.ROOT), normalized, 900)
                    } ?: 0,
                )
            if (score > 0) {
                results +=
                    UniverseSearchResult(
                        kind = UniverseSearchKind.GALAXY,
                        id = galaxy.id,
                        title = galaxy.name,
                        subtitle =
                        aliases.firstOrNull {
                            it.lowercase(Locale.ROOT).contains(normalized)
                        },
                        score = score,
                    )
            }
        }

        if (!galaxiesOnly) snapshot.atoms.forEach { atom ->
            if (withinGalaxy != null && snapshot.activeMembershipsByAtom[atom.id].orEmpty().none { it.galaxyId == withinGalaxy }) return@forEach
            val searchable = snapshot.searchTextByAtomId[atom.id].orEmpty()
            val score = matchScore(searchable, normalized, 700)
            if (score > 0) {
                results +=
                    UniverseSearchResult(
                        kind = UniverseSearchKind.ATOM,
                        id = atom.id,
                        title = atom.topic?.takeIf { it.isNotBlank() } ?: atom.statement,
                        subtitle =
                        atom.statement.takeIf {
                            atom.topic != null && it != atom.topic
                        },
                        score = score + if (atom.pinned) 10 else 0,
                    )
            }
        }

        return results
            .sortedWith(
                compareByDescending<UniverseSearchResult> { it.score }
                    .thenBy { if (it.kind == UniverseSearchKind.GALAXY) 0 else 1 }
                    .thenBy { it.title.lowercase(Locale.ROOT) }
                    .thenBy { it.id },
            )
            .take(limit.coerceAtMost(MAX_RESULTS))
    }

    fun locateAtom(
        snapshot: UniverseSnapshot,
        atomId: String,
        focusedGalaxyId: String?,
    ): AtomLocateTarget {
        val memberships = snapshot.activeMembershipsByAtom[atomId].orEmpty()

        if (
            focusedGalaxyId != null &&
            memberships.any { it.galaxyId == focusedGalaxyId }
        ) {
            return AtomLocateTarget(
                atomId = atomId,
                galaxyId = focusedGalaxyId,
                kind = AtomLocateKind.FOCUSED_MEMBERSHIP,
            )
        }

        snapshot.anchorByAtom[atomId]?.let { anchor ->
            return AtomLocateTarget(
                atomId = atomId,
                galaxyId = anchor,
                kind = AtomLocateKind.ANCHOR,
            )
        }

        memberships.firstOrNull()?.let { membership ->
            return AtomLocateTarget(
                atomId = atomId,
                galaxyId = membership.galaxyId,
                kind = AtomLocateKind.ACTIVE_MEMBERSHIP,
            )
        }

        return AtomLocateTarget(
            atomId = atomId,
            galaxyId = null,
            kind = AtomLocateKind.DRIFTING,
        )
    }

    private fun matchScore(
        text: String,
        query: String,
        base: Int,
    ): Int {
        if (text.isBlank()) return 0
        return when {
            text == query -> base + 80
            text.startsWith(query) -> base + 50
            text.contains(query) -> base
            else -> 0
        }
    }
}
