package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor

/** Exercise ordinary automatic placements; the deprecated arbitrary actorId adapter
 * always identifies an Aire manual placement and locks the membership. */
internal suspend fun assignReviewFixture(service: MemoryGalaxyService, repo: MemoryGalaxyRepository,
    library: String, actor: String, id: String, home: String, why: String): Boolean {
    service.assign(library, UniverseActor.Auto(actor, "synthetic-review"), listOf(id), home, reason = why)
    return home in repo.galaxyIdsForAtom(id) && service.memberships(library,id).any { it.galaxyId == home && !it.locked }
}
