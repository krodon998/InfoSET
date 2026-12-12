package me.rerere.rikkahub.ui.pages.software.universe

enum class GalaxyMorphology {
    SPIRAL,
    ELLIPTICAL,
    IRREGULAR,
    RING,
    DWARF,
}

data class GalaxyMorphologyFacts(
    val memberCount: Int,
    val galaxyCreatedAt: Long,
    val earliestMemberAt: Long? = null,
    val latestMemberAt: Long? = null,
    val meanStability: Double? = null,
    val cohesion: Double? = null,
    val recentMergeAt: Long? = null,
    val formHint: String? = null,
)

object GalaxyMorphologyResolver {
    const val DWARF_MEMBER_LIMIT = 12
    const val LOW_COHESION_THRESHOLD = 0.45
    const val ELLIPTICAL_STABILITY_THRESHOLD = 0.72

    private const val DAY_MS = 86_400_000L
    private const val YOUNG_DAYS = 30L
    private const val QUIET_DAYS = 60L
    private const val RING_DAYS = 30L

    fun resolve(
        facts: GalaxyMorphologyFacts,
        now: Long,
    ): GalaxyMorphology {
        hinted(facts.formHint)?.let { return it }

        val mergeAge = facts.recentMergeAt?.let { (now - it).coerceAtLeast(0L) }
        if (mergeAge != null && mergeAge <= RING_DAYS * DAY_MS) {
            return GalaxyMorphology.RING
        }

        if (facts.memberCount < DWARF_MEMBER_LIMIT) {
            return GalaxyMorphology.DWARF
        }

        val galaxyAge = (now - facts.galaxyCreatedAt).coerceAtLeast(0L)
        val lowCohesion =
            facts.cohesion?.let { it < LOW_COHESION_THRESHOLD } == true
        if (galaxyAge < YOUNG_DAYS * DAY_MS || lowCohesion) {
            return GalaxyMorphology.IRREGULAR
        }

        val newestMemberAge =
            facts.latestMemberAt?.let { (now - it).coerceAtLeast(0L) } ?: 0L
        val stable =
            (facts.meanStability ?: 0.0) >= ELLIPTICAL_STABILITY_THRESHOLD
        if (newestMemberAge >= QUIET_DAYS * DAY_MS && stable) {
            return GalaxyMorphology.ELLIPTICAL
        }

        return GalaxyMorphology.SPIRAL
    }

    private fun hinted(value: String?): GalaxyMorphology? =
        when (value?.trim()?.lowercase()) {
            "spiral" -> GalaxyMorphology.SPIRAL
            "elliptical" -> GalaxyMorphology.ELLIPTICAL
            "irregular" -> GalaxyMorphology.IRREGULAR
            "ring" -> GalaxyMorphology.RING
            "dwarf" -> GalaxyMorphology.DWARF
            else -> null
        }
}
