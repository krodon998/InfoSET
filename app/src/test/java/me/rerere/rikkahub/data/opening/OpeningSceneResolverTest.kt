package me.rerere.rikkahub.data.opening

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class OpeningSceneResolverTest {
    private val catalog = OpeningMapCatalog.read(java.io.File("src/main/assets/converter/maps.json").readText())
    private val allowed = setOf("clear/day", "clear/dusk", "after_rain/day", "downpour/night", "snow/day", "snow/dusk", "snow/night")
    private val fallback = OpeningPreferences(OpeningChoice("villa", OpeningMode.FIXED), OpeningEnvironment.SNOW_DUSK,
        OpeningMode.AI)
    private fun key(env: OpeningEnvironment) = "${env.weather}/${env.timeOfDay}"

    @Test fun openingDisplayFrequencyHasExactLaunchPolicy() {
        val today = "2026-12-03"
        assertTrue(shouldShowOpening(OpeningDisplayFrequency.EVERY_TIME, today, today))
        assertTrue(shouldShowOpening(OpeningDisplayFrequency.DAILY_FIRST, "2026-12-02", today))
        assertFalse(shouldShowOpening(OpeningDisplayFrequency.DAILY_FIRST, today, today))
        assertFalse(shouldShowOpening(OpeningDisplayFrequency.NEVER, null, today))
    }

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
        val resolver = OpeningSceneResolver(catalog, random = Random(330))
        val opens = List(150) { resolver.resolve(fallback.copy(environmentMode = OpeningMode.RANDOM)) }
        assertEquals(allowed, opens.map { "${it.weather}/${it.timeOfDay}" }.toSet())
        assertTrue(opens.zipWithNext().any { (a, b) -> a.environment == b.environment })
        assertTrue(opens.all { it.scene == "villa" && it.weatherSource == OpeningSource.RANDOM })
    }

    @Test fun aiAcceptsOnlyCompleteLegalPairs() {
        for (w in OpeningOptions.weather.keys + listOf("thunder", "?", null)) for (t in OpeningOptions.times.keys + listOf("?", null)) {
            val result = OpeningSceneResolver(catalog, { OpeningSuggestion(weather = w, timeOfDay = t) }).resolve(fallback)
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
            val result = OpeningSceneResolver(catalog, weather = { obs }).resolve(prefs)
            assertEquals(env, result.environment)
            assertEquals(OpeningSource.REAL_WEATHER, result.weatherSource)
        }
        for (obs in listOf(null, OpeningWeatherObservation(OpeningSky.OTHER), OpeningWeatherObservation(OpeningSky.CLEAR, isNight = true))) {
            val result = OpeningSceneResolver(catalog, weather = { obs }).resolve(prefs)
            assertEquals(fallback.environment, result.environment)
            assertEquals(OpeningSource.FALLBACK, result.weatherSource)
        }
        assertEquals(fallback.environment, OpeningSceneResolver(catalog, ai = { error("offline") }).resolve(fallback).environment)
        val independent = OpeningSceneResolver(catalog, { OpeningSuggestion(scene = "glass") }, { error("offline") })
            .resolve(prefs.copy(scene = OpeningChoice("villa", OpeningMode.AI)))
        assertEquals("villa", independent.scene)
        assertEquals(OpeningSource.FALLBACK, independent.weatherSource)
    }

    @Test fun onlyPublishedMapsAndTheirOwnPairsCanOpen() {
        assertEquals(listOf("villa"), catalog.maps.map { it.id })
        assertEquals(allowed, catalog.maps.single().environments.map(::key).toSet())
        val snow = OpeningEnvironment.SNOW_DUSK
        val limited = OpeningMap("sample", "样图", listOf(snow))
        val twoMaps = OpeningMapCatalog(catalog.maps + limited)
        val resolver = OpeningSceneResolver(twoMaps, { OpeningSuggestion(scene = "sample", weather = "clear", timeOfDay = "day") },
            { OpeningWeatherObservation(OpeningSky.HEAVY_RAIN) })
        for (mode in OpeningMode.entries) {
            val result = resolver.resolve(fallback.copy(scene = OpeningChoice("sample", OpeningMode.FIXED), environmentMode = mode))
            assertEquals("sample", result.scene)
            assertEquals(snow, result.environment)
        }
        assertEquals("villa", OpeningSceneResolver(catalog).resolve(fallback.copy(scene = OpeningChoice("train", OpeningMode.FIXED))).scene)
        assertEquals(snow, resolver.resolve(fallback.copy(scene = OpeningChoice("villa", OpeningMode.AI))).environment)
    }

    @Test fun nineLegacyIdsAndCanonicalRoundTrips() {
        val legacy = mapOf("sunbreak" to "after_rain/day", "sunshower" to "after_rain/day", "downpour" to "downpour/night",
            "thunder" to "downpour/night", "dawn" to "clear/day", "dusk" to "clear/dusk", "gale" to "after_rain/day",
            "snowdawn" to "snow/day", "snownight" to "snow/night")
        for ((id, expected) in legacy) {
            val prefs = Json.decodeFromString<OpeningPreferences>("""{"weather":{"id":"$id","mode":"AI"},"trace":{"id":"notes","mode":"AI"}}""")
            assertEquals(expected, key(prefs.environment))
            assertEquals(OpeningMode.AI, prefs.environmentMode)
            assertFalse(Json { encodeDefaults = true }.encodeToString(prefs).contains("\"trace\""))
        }
        for (env in OpeningEnvironment.entries) {
            val prefs = fallback.copy(environment = env)
            val wire = Json.encodeToString(prefs)
            assertTrue(wire.contains(""""timeOfDay":"${env.timeOfDay}""""))
            assertEquals(prefs, Json.decodeFromString<OpeningPreferences>(wire))
            assertEquals(env, OpeningSceneResolver(catalog).resolve(prefs.copy(environmentMode = OpeningMode.FIXED)).environment)
        }
        for (mode in OpeningDestination.entries) {
            val never = fallback.copy(displayFrequency = OpeningDisplayFrequency.NEVER, directMode = mode)
            assertEquals(never, Json.decodeFromString<OpeningPreferences>(Json.encodeToString(never)))
        }
        assertEquals(OpeningDestination.SOFTWARE, Json.decodeFromString<OpeningPreferences>("""{"displayFrequency":"NEVER"}""").directMode)
    }
}
