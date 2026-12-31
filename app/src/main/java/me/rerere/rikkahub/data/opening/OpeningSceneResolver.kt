package me.rerere.rikkahub.data.opening

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class OpeningMode { RANDOM, FIXED, AI, REAL_WEATHER }

@Serializable
data class OpeningChoice(val id: String, val mode: OpeningMode = OpeningMode.RANDOM)

object OpeningOptions {
    val weather = mapOf("clear" to "晴", "after_rain" to "雨后晴", "downpour" to "大雨", "snow" to "大雪")
    val times = mapOf("day" to "白日", "dusk" to "黄昏", "night" to "夜晚")
}

data class OpeningSuggestion(val scene: String? = null, val weather: String? = null, val timeOfDay: String? = null)

/** Providers expose already authorized, cached snapshots. Null means no current result. */
fun interface OpeningAiSource { fun current(): OpeningSuggestion? }

fun interface OpeningWeatherSource { fun current(): OpeningWeatherObservation? }

enum class OpeningSky { CLEAR, CLEARING_AFTER_RAIN, SUNSHOWER, HEAVY_RAIN, THUNDERSTORM, SUNRISE, SUNSET, HIGH_WIND, SNOW, OTHER }

data class OpeningWeatherObservation(val sky: OpeningSky, val isNight: Boolean = false, val isDusk: Boolean = false)

fun OpeningWeatherObservation.environment(): OpeningEnvironment? {
    val time = when {
        isDusk -> "dusk"
        isNight -> "night"
        else -> "day"
    }
    return when (sky) {
        OpeningSky.CLEAR -> OpeningEnvironment.find("clear", time)
        OpeningSky.CLEARING_AFTER_RAIN -> OpeningEnvironment.find("after_rain", time)
        OpeningSky.HEAVY_RAIN, OpeningSky.THUNDERSTORM -> OpeningEnvironment.DOWNPOUR_NIGHT
        OpeningSky.SUNRISE -> OpeningEnvironment.CLEAR_DAY
        OpeningSky.SUNSET -> OpeningEnvironment.CLEAR_DUSK
        OpeningSky.SNOW -> OpeningEnvironment.find("snow", time)
        OpeningSky.SUNSHOWER, OpeningSky.HIGH_WIND, OpeningSky.OTHER -> null
    }
}

enum class OpeningSource { FIXED, RANDOM, AI, REAL_WEATHER, FALLBACK }

data class OpeningSceneConfig(
    val scene: String, val environment: OpeningEnvironment,
    val sceneSource: OpeningSource, val weatherSource: OpeningSource,
) : java.io.Serializable {
    val weather get() = environment.weather
    val timeOfDay get() = environment.timeOfDay
}

class OpeningSceneResolver(
    val catalog: OpeningMapCatalog,
    private val ai: OpeningAiSource? = null,
    private val weather: OpeningWeatherSource? = null,
    private val random: Random = Random.Default,
) {
    fun resolve(prefs: OpeningPreferences): OpeningSceneConfig {
        val suggestion = if (OpeningMode.AI in listOf(prefs.scene.mode, prefs.environmentMode)) {
            available { ai?.current() }
        } else null
        val preferred = catalog.preferred(prefs.scene.id)
        val scene = when (prefs.scene.mode) {
            OpeningMode.RANDOM -> catalog.maps.random(random) to OpeningSource.RANDOM
            OpeningMode.FIXED -> preferred to if (preferred.id == prefs.scene.id) OpeningSource.FIXED else OpeningSource.FALLBACK
            OpeningMode.AI -> catalog.maps.firstOrNull { it.id == suggestion?.scene }?.let { it to OpeningSource.AI }
                ?: (preferred to OpeningSource.FALLBACK)
            OpeningMode.REAL_WEATHER -> preferred to OpeningSource.FALLBACK
        }
        val map = scene.first
        val backup = map.fit(prefs.environment)
        val climate = when (prefs.environmentMode) {
            OpeningMode.RANDOM -> map.environments.random(random) to OpeningSource.RANDOM
            OpeningMode.FIXED -> backup to OpeningSource.FIXED
            OpeningMode.AI -> OpeningEnvironment.find(suggestion?.weather, suggestion?.timeOfDay) to OpeningSource.AI
            OpeningMode.REAL_WEATHER -> available { weather?.current()?.environment() } to OpeningSource.REAL_WEATHER
        }
        val candidate = climate.first
        val resolved = if (candidate != null && candidate in map.environments) candidate to climate.second
            else backup to OpeningSource.FALLBACK
        return OpeningSceneConfig(map.id, resolved.first, scene.second, resolved.second)
    }

    private fun <T> available(read: () -> T?): T? = try {
        read()
    } catch (e: java.util.concurrent.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

}
