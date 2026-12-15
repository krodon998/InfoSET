package me.rerere.rikkahub.data.memory.universe.analyzer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GalaxyNamerTest {
    @Test
    fun deterministicFallbackPrefersHighestIdfTagBeforeTopicAndPeople() = runBlocking<Unit> {
        val members =
            listOf(
                GalaxyNamingFact(
                    id = "a",
                    statement = "alpha",
                    tags = listOf("common", "rare-tag"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
                GalaxyNamingFact(
                    id = "b",
                    statement = "beta",
                    tags = listOf("common", "rare-tag"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
                GalaxyNamingFact(
                    id = "c",
                    statement = "gamma",
                    tags = listOf("common"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
                GalaxyNamingFact(
                    id = "d",
                    statement = "delta",
                    tags = listOf("common"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
            )
        val suggestion = GalaxyNamer(null, null).name(
            memoryId = "test:library",
            proposalId = "proposal",
            members = members,
            now = 1_700_000_000_000L,
        )
        assertEquals("rare-tag", suggestion.name)
        assertFalse(suggestion.usedModel)
    }

    @Test
    fun fallbackUsesDeterministicDateWhenAllFeaturesAreUbiquitous() {
        val members =
            listOf(
                GalaxyNamingFact(
                    id = "a",
                    statement = "alpha",
                    tags = listOf("common"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
                GalaxyNamingFact(
                    id = "b",
                    statement = "beta",
                    tags = listOf("common"),
                    topic = "topic",
                    people = listOf("隐", "Aire"),
                ),
            )
        val first = GalaxyNamer.fallback(members, 1_700_000_000_000L)
        val second = GalaxyNamer.fallback(members.reversed(), 1_700_000_000_000L)
        assertEquals(first, second)
        assertEquals("未命名星系 · 2023-11-14", first.name)
    }
}
