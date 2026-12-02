package me.rerere.rikkahub.data.opening

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class OpeningMode { RANDOM, FIXED, AI, REAL_WEATHER }

@Serializable
data class OpeningChoice(val id: String, val mode: OpeningMode = OpeningMode.RANDOM)

object OpeningOptions {
    val scenes = mapOf("lodge" to "跨山溪的廊屋", "tide" to "潮汐观测站", "coast" to "海边小别墅",
        "duplex" to "双层小公寓", "villa" to "泳池别墅", "garden" to "池塘花园", "studio" to "阁楼工作间",
        "glass" to "临水温室", "train" to "夜车卧铺", "roof" to "旧城屋顶厨房")
    val weather = mapOf("clear" to "晴", "after_rain" to "雨后晴", "downpour" to "大雨", "snow" to "大雪")
    val times = mapOf("day" to "白日", "dusk" to "黄昏", "night" to "夜晚")
    val traces = mapOf("draft" to "摊开的设计稿", "notes" to "写了一半的手记", "scraps" to "散开的废纸")
}

data class OpeningSuggestion(val scene: String? = null, val weather: String? = null, val trace: String? = null, val timeOfDay: String? = null)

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
    val scene: String, val environment: OpeningEnvironment, val trace: String,
    val sceneSource: OpeningSource, val weatherSource: OpeningSource, val traceSource: OpeningSource,
) : java.io.Serializable {
    val weather get() = environment.weather
    val timeOfDay get() = environment.timeOfDay
}

class OpeningSceneResolver(
    private val ai: OpeningAiSource? = null,
    private val weather: OpeningWeatherSource? = null,
    private val random: Random = Random.Default,
) {
    fun resolve(prefs: OpeningPreferences): OpeningSceneConfig {
        val suggestion = if (OpeningMode.AI in listOf(prefs.scene.mode, prefs.environmentMode, prefs.trace.mode)) {
            available { ai?.current() }
        } else null
        val scene = select(prefs.scene, OpeningOptions.scenes, suggestion?.scene)
        val climate = when (prefs.environmentMode) {
            OpeningMode.RANDOM -> OpeningEnvironment.entries.random(random) to OpeningSource.RANDOM
            OpeningMode.FIXED -> prefs.environment to OpeningSource.FIXED
            OpeningMode.AI -> OpeningEnvironment.find(suggestion?.weather, suggestion?.timeOfDay) to OpeningSource.AI
            OpeningMode.REAL_WEATHER -> available { weather?.current()?.environment() } to OpeningSource.REAL_WEATHER
        }
        val resolved = if (climate.first == null) prefs.environment to OpeningSource.FALLBACK
            else requireNotNull(climate.first) to climate.second
        val trace = select(prefs.trace, OpeningOptions.traces, suggestion?.trace)
        return OpeningSceneConfig(scene.first, resolved.first, trace.first, scene.second, resolved.second, trace.second)
    }

    private fun <T> available(read: () -> T?): T? = try {
        read()
    } catch (e: java.util.concurrent.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun select(choice: OpeningChoice, options: Map<String, String>, suggestion: String?, observation: String? = null): Pair<String, OpeningSource> {
        val (id, source) = when (choice.mode) {
            OpeningMode.RANDOM -> return options.keys.random(random) to OpeningSource.RANDOM
            OpeningMode.FIXED -> choice.id to OpeningSource.FIXED
            OpeningMode.AI -> suggestion to OpeningSource.AI
            OpeningMode.REAL_WEATHER -> observation to OpeningSource.REAL_WEATHER
        }
        return if (id != null && id in options) id to source
        else (choice.id.takeIf { it in options } ?: options.keys.first()) to OpeningSource.FALLBACK
    }
}
