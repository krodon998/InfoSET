package me.rerere.rikkahub.data.memory.universe

import me.rerere.rikkahub.data.db.dao.MemoryGalaxyDAO
import me.rerere.rikkahub.data.db.dao.MemoryUniverseDAO
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity

sealed interface GalaxyResolution {
    data class Resolved(
        val galaxy: MemoryGalaxyEntity,
        val path: List<String>,
    ) : GalaxyResolution {
        val resolvedFrom: String?
            get() = path.firstOrNull()?.takeIf { path.size > 1 }
    }

    data class Split(
        val source: MemoryGalaxyEntity,
        val children: List<MemoryGalaxyEntity>,
        val path: List<String>,
    ) : GalaxyResolution
}

internal class GalaxyResolver(
    private val loadGalaxy: suspend (String) -> MemoryGalaxyEntity?,
    private val loadLineage: suspend (String) -> List<MemoryGalaxyLineageEntity>,
    private val maxRedirectHops: Int = 8,
) {
    constructor(
        galaxyDao: MemoryGalaxyDAO,
        universeDao: MemoryUniverseDAO,
    ) : this(
        loadGalaxy = galaxyDao::getGalaxy,
        loadLineage = universeDao::lineageByParent,
    )

    suspend fun resolve(memoryId: String, galaxyId: String): GalaxyResolution {
        require(memoryId.isNotBlank()) { "memoryId must not be blank" }
        require(galaxyId.isNotBlank()) { "galaxyId must not be blank" }

        val path = mutableListOf<String>()
        val visited = linkedSetOf<String>()
        var currentId = galaxyId
        var redirects = 0

        while (true) {
            if (!visited.add(currentId)) {
                throw ResolutionCycle(path + currentId)
            }

            val current = loadGalaxy(currentId) ?: throw NotFound(currentId)
            if (current.memoryId != memoryId) {
                throw CrossLibrary(current.id, memoryId, current.memoryId)
            }
            path += current.id

            when (current.status) {
                "MERGED" -> {
                    if (redirects >= maxRedirectHops) {
                        throw ResolutionDepthExceeded(path)
                    }
                    currentId = current.redirectToId?.takeIf { it.isNotBlank() } ?: throw NotFound(current.id)
                    redirects += 1
                }

                "SPLIT" -> {
                    val splitEdges = loadLineage(current.id).filter { it.kind == "SPLIT" }
                    for (edge in splitEdges) {
                        if (edge.memoryId != memoryId) {
                            throw CrossLibrary(edge.childId, memoryId, edge.memoryId)
                        }
                    }
                    val childIds =
                        splitEdges.asSequence()
                            .map { it.childId }
                            .distinct()
                            .sorted()
                            .toList()
                    val children =
                        childIds.map { childId ->
                            if (childId in visited) throw ResolutionCycle(path + childId)
                            val child = loadGalaxy(childId) ?: throw NotFound(childId)
                            if (child.memoryId != memoryId) {
                                throw CrossLibrary(child.id, memoryId, child.memoryId)
                            }
                            child
                        }
                    return GalaxyResolution.Split(
                        source = current,
                        children = children,
                        path = path.toList(),
                    )
                }

                else ->
                    return GalaxyResolution.Resolved(
                        galaxy = current,
                        path = path.toList(),
                    )
            }
        }
    }
}
