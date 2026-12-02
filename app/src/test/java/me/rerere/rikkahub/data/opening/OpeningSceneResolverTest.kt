package me.rerere.rikkahub.data.opening

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class OpeningSceneResolverTest {
    private fun fixed(id: String) = OpeningChoice(id, OpeningMode.FIXED)
    private fun ai(id: String) = OpeningChoice(id, OpeningMode.AI)

    @Test fun fixedAndRandomDimensionsAreIndependent() {
        val resolver = OpeningSceneResolver(random = Random(330))
        val prefs = OpeningPreferences(scene = fixed("villa"), trace = fixed("notes"))
        val opens = List(100) { resolver.resolve(prefs) }
        assertEquals(setOf("villa"), opens.map { it.scene }.toSet())
        assertEquals(setOf("notes"), opens.map { it.trace }.toSet())
        assertEquals(OpeningOptions.weather.keys, opens.map { it.weather }.toSet())
        val rainy = List(100) { resolver.resolve(OpeningPreferences(weather = fixed("downpour"))) }
        assertEquals(setOf("downpour"), rainy.map { it.weather }.toSet())
        assertEquals(OpeningOptions.scenes.keys, rainy.map { it.scene }.toSet())
        assertEquals(OpeningOptions.traces.keys, rainy.map { it.trace }.toSet())
        assertTrue(rainy.zipWithNext().any { (a, b) -> a.scene == b.scene })
    }

    @Test fun missingAndInvalidResultsUseSelectedFallbacks() {
        val prefs = OpeningPreferences(ai("roof"), OpeningChoice("gale", OpeningMode.REAL_WEATHER), ai("scraps"))
        val expected = OpeningSceneConfig("roof", "gale", "scraps", OpeningSource.FALLBACK, OpeningSource.FALLBACK, OpeningSource.FALLBACK)
        assertEquals(expected, OpeningSceneResolver().resolve(prefs))
        assertEquals(expected, OpeningSceneResolver({ OpeningSuggestion(scene = "unsupported") },
            { OpeningWeatherObservation(OpeningSky.OTHER) }).resolve(prefs))
        assertEquals(expected, OpeningSceneResolver({ error("unavailable") }, { error("unavailable") }).resolve(prefs))
        val invalid = OpeningSceneResolver().resolve(OpeningPreferences(fixed("gone"), fixed("gone"), ai("gone")))
        assertEquals(expected.copy(scene = "lodge", weather = "sunbreak", trace = "draft"), invalid)
    }

    @Test fun realWeatherAndAuthorizedAiSnapshotResolveIndependently() {
        var calls = 0
        var observations = 0
        val resolver = OpeningSceneResolver({ calls++; OpeningSuggestion("glass", "thunder", "notes") },
            { observations++; OpeningWeatherObservation(OpeningSky.SNOW, isNight = true) })
        resolver.resolve(OpeningPreferences())
        assertEquals(0, calls)
        assertEquals(0, observations)
        val resolved = resolver.resolve(OpeningPreferences(ai("villa"), OpeningChoice("dawn", OpeningMode.REAL_WEATHER), ai("scraps")))
        assertEquals(OpeningSceneConfig("glass", "snownight", "notes", OpeningSource.AI, OpeningSource.REAL_WEATHER, OpeningSource.AI), resolved)
        assertEquals(1, calls)
        assertEquals(1, observations)
        assertEquals("thunder", resolver.resolve(OpeningPreferences(scene = fixed("lodge"), weather = ai("dusk"))).weather)
        assertEquals(1, observations)
    }
}
