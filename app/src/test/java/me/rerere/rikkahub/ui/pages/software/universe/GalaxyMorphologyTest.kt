package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Test

class GalaxyMorphologyTest {
    @Test
    fun coversEveryAutomaticMorphology() {
        assertEquals(
            GalaxyMorphology.DWARF,
            GalaxyMorphologyResolver.resolve(
                facts(memberCount = 6),
                NOW,
            ),
        )
        assertEquals(
            GalaxyMorphology.IRREGULAR,
            GalaxyMorphologyResolver.resolve(
                facts(memberCount = 20, galaxyCreatedAt = NOW - days(10)),
                NOW,
            ),
        )
        assertEquals(
            GalaxyMorphology.ELLIPTICAL,
            GalaxyMorphologyResolver.resolve(
                facts(
                    memberCount = 24,
                    latestMemberAt = NOW - days(75),
                    meanStability = 0.88,
                ),
                NOW,
            ),
        )
        assertEquals(
            GalaxyMorphology.RING,
            GalaxyMorphologyResolver.resolve(
                facts(memberCount = 24, recentMergeAt = NOW - days(7)),
                NOW,
            ),
        )
        assertEquals(
            GalaxyMorphology.SPIRAL,
            GalaxyMorphologyResolver.resolve(
                facts(
                    memberCount = 24,
                    earliestMemberAt = NOW - days(120),
                    latestMemberAt = NOW - days(4),
                    meanStability = 0.50,
                ),
                NOW,
            ),
        )
    }

    @Test
    fun formHintOverridesAutomaticChoice() {
        val input =
            facts(
                memberCount = 30,
                recentMergeAt = NOW - days(3),
                formHint = "elliptical",
            )

        assertEquals(
            GalaxyMorphology.ELLIPTICAL,
            GalaxyMorphologyResolver.resolve(input, NOW),
        )
    }

    @Test
    fun sameFactsAndNowAreDeterministic() {
        val input =
            facts(
                memberCount = 18,
                galaxyCreatedAt = NOW - days(90),
                earliestMemberAt = NOW - days(100),
                latestMemberAt = NOW - days(20),
                cohesion = 0.8,
            )

        assertEquals(
            GalaxyMorphologyResolver.resolve(input, NOW),
            GalaxyMorphologyResolver.resolve(input, NOW),
        )
    }

    private fun facts(
        memberCount: Int,
        galaxyCreatedAt: Long = NOW - days(120),
        earliestMemberAt: Long? = NOW - days(120),
        latestMemberAt: Long? = NOW - days(5),
        meanStability: Double? = 0.6,
        cohesion: Double? = 0.8,
        recentMergeAt: Long? = null,
        formHint: String? = null,
    ) =
        GalaxyMorphologyFacts(
            memberCount = memberCount,
            galaxyCreatedAt = galaxyCreatedAt,
            earliestMemberAt = earliestMemberAt,
            latestMemberAt = latestMemberAt,
            meanStability = meanStability,
            cohesion = cohesion,
            recentMergeAt = recentMergeAt,
            formHint = formHint,
        )

    private companion object {
        const val DAY_MS = 86_400_000L
        const val NOW = 2_000_000_000_000L

        fun days(value: Long) = value * DAY_MS
    }
}
