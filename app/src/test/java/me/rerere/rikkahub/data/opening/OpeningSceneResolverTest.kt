package me.rerere.rikkahub.data.opening

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class OpeningSceneResolverTest {
    private val allowed = setOf("clear/day", "clear/dusk", "after_rain/day", "downpour/night", "snow/day", "snow/dusk", "snow/night")
    private val fallback = OpeningPreferences(OpeningChoice("roof", OpeningMode.FIXED), OpeningEnvironment.SNOW_DUSK,
        OpeningChoice("notes", OpeningMode.FIXED), OpeningMode.AI)
    private fun key(env: OpeningEnvironment) = "${env.weather}/${env.timeOfDay}"

    @Test fun allowListAndManualEdits() {
        assertEquals(allowed, OpeningEnvironment.entries.map(::key).toSet())
        for (w in OpeningOptions.weather.keys) for (t in OpeningOptions.times.keys) {
            val env = OpeningEnvironment.find(w, t)
            assertEquals("$w/$t" in allowed, env != null)
            for (start in OpeningEnvironment.entries) {
                assertEquals(w, start.withWeather(w).weather)
                assertEquals(t, start.withTimeOfDay(t).timeOfDay)
                assertEquals(OpeningEnvironment.find(w, start.timeOfDay) ?: OpeningEnvironment.entries.first { it.weather == w }, start.withWeather(w))
                assertEquals(OpeningEnvironment.find(start.weather, t) ?: OpeningEnvironment.entries.first { it.timeOfDay == t }, start.withTimeOfDay(t))
            }
        }
    }

    @Test fun randomDrawsWholePairsWithReplacementAndLeavesOtherChoicesAlone() {
        val resolver = OpeningSceneResolver(random = Random(330))
        val opens = List(150) { resolver.resolve(fallback.copy(environmentMode = OpeningMode.RANDOM)) }
        assertEquals(allowed, opens.map { "${it.weather}/${it.timeOfDay}" }.toSet())
        assertTrue(opens.zipWithNext().any { (a, b) -> a.environment == b.environment })
        assertTrue(opens.all { it.scene == "roof" && it.trace == "notes" && it.weatherSource == OpeningSource.RANDOM })
    }

    @Test fun aiAcceptsOnlyCompleteLegalPairs() {
        for (w in OpeningOptions.weather.keys + listOf("thunder", "?", null)) for (t in OpeningOptions.times.keys + listOf("?", null)) {
            val result = OpeningSceneResolver({ OpeningSuggestion(weather = w, timeOfDay = t) }).resolve(fallback)
            val expected = OpeningEnvironment.find(w, t)
            assertEquals(expected ?: fallback.environment, result.environment)
            assertEquals(if (expected == null) OpeningSource.FALLBACK else OpeningSource.AI, result.weatherSource)
        }
    }

    @Test fun realWeatherAndMissingSources() {
        val observations = listOf(
            OpeningWeatherObservation(OpeningSky.CLEAR), OpeningWeatherObservation(OpeningSky.CLEAR, isDusk = true),
            OpeningWeatherObservation(OpeningSky.CLEARING_AFTER_RAIN), OpeningWeatherObservation(OpeningSky.HEAVY_RAIN),
            OpeningWeatherObservation(OpeningSky.SNOW), OpeningWeatherObservation(OpeningSky.SNOW, isDusk = true),
            OpeningWeatherObservation(OpeningSky.SNOW, isNight = true))
        val prefs = fallback.copy(environmentMode = OpeningMode.REAL_WEATHER)
        observations.zip(OpeningEnvironment.entries).forEach { (obs, env) ->
            val result = OpeningSceneResolver(weather = { obs }).resolve(prefs)
            assertEquals(env, result.environment)
            assertEquals(OpeningSource.REAL_WEATHER, result.weatherSource)
        }
        for (obs in listOf(null, OpeningWeatherObservation(OpeningSky.OTHER), OpeningWeatherObservation(OpeningSky.CLEAR, isNight = true))) {
            val result = OpeningSceneResolver(weather = { obs }).resolve(prefs)
            assertEquals(fallback.environment, result.environment)
            assertEquals(OpeningSource.FALLBACK, result.weatherSource)
        }
        assertEquals(fallback.environment, OpeningSceneResolver(ai = { error("offline") }).resolve(fallback).environment)
        val independent = OpeningSceneResolver({ OpeningSuggestion(scene = "glass", trace = "draft") }, { error("offline") })
            .resolve(prefs.copy(scene = OpeningChoice("roof", OpeningMode.AI), trace = OpeningChoice("notes", OpeningMode.AI)))
        assertEquals("glass", independent.scene)
        assertEquals("draft", independent.trace)
        assertEquals(OpeningSource.FALLBACK, independent.weatherSource)
    }

    @Test fun nineLegacyIdsAndCanonicalRoundTrips() {
        val legacy = mapOf("sunbreak" to "after_rain/day", "sunshower" to "after_rain/day", "downpour" to "downpour/night",
            "thunder" to "downpour/night", "dawn" to "clear/day", "dusk" to "clear/dusk", "gale" to "after_rain/day",
            "snowdawn" to "snow/day", "snownight" to "snow/night")
        for ((id, expected) in legacy) {
            val prefs = Json.decodeFromString<OpeningPreferences>("""{"weather":{"id":"$id","mode":"AI"}}""")
            assertEquals(expected, key(prefs.environment))
            assertEquals(OpeningMode.AI, prefs.environmentMode)
        }
        for (env in OpeningEnvironment.entries) {
            val prefs = fallback.copy(environment = env)
            val wire = Json.encodeToString(prefs)
            assertTrue(wire.contains(""""timeOfDay":"${env.timeOfDay}""""))
            assertEquals(prefs, Json.decodeFromString<OpeningPreferences>(wire))
            assertEquals(env, OpeningSceneResolver().resolve(prefs.copy(environmentMode = OpeningMode.FIXED)).environment)
        }
    }
}
