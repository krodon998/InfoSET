package me.rerere.rikkahub.data.opening

import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class OpeningMode { RANDOM, FIXED, AI, REAL_WEATHER }

@Serializable
data class OpeningChoice(val id: String, val mode: OpeningMode = OpeningMode.RANDOM)

@Serializable
data class OpeningPreferences(
    val scene: OpeningChoice = OpeningChoice("lodge"),
    val weather: OpeningChoice = OpeningChoice("sunbreak"),
    val trace: OpeningChoice = OpeningChoice("draft"),
)

object OpeningOptions {
    val scenes = mapOf("lodge" to "跨山溪的廊屋", "tide" to "潮汐观测站", "coast" to "海边小别墅",
        "duplex" to "双层小公寓", "villa" to "泳池别墅", "garden" to "池塘花园", "studio" to "阁楼工作间",
        "glass" to "临水温室", "train" to "夜车卧铺", "roof" to "旧城屋顶厨房")
    val weather = mapOf("sunbreak" to "雨后晨光", "sunshower" to "太阳雨", "downpour" to "昏暗大雨",
        "thunder" to "雷雨", "dawn" to "晨光", "dusk" to "暮光", "gale" to "乌云大风",
        "snowdawn" to "大雪初晨", "snownight" to "雪夜")
    val traces = mapOf("draft" to "摊开的设计稿", "notes" to "写了一半的手记", "scraps" to "散开的废纸")
}

data class OpeningSuggestion(val scene: String? = null, val weather: String? = null, val trace: String? = null)

/** Providers expose already authorized, cached snapshots. Null means no current result. */
fun interface OpeningAiSource { fun current(): OpeningSuggestion? }

fun interface OpeningWeatherSource { fun current(): OpeningWeatherObservation? }

enum class OpeningSky { CLEARING_AFTER_RAIN, SUNSHOWER, HEAVY_RAIN, THUNDERSTORM, SUNRISE, SUNSET, HIGH_WIND, SNOW, OTHER }

data class OpeningWeatherObservation(val sky: OpeningSky, val isNight: Boolean = false)

fun OpeningWeatherObservation.toOpeningWeatherId(): String? = when (sky) {
    OpeningSky.CLEARING_AFTER_RAIN -> "sunbreak"
    OpeningSky.SUNSHOWER -> "sunshower"
    OpeningSky.HEAVY_RAIN -> "downpour"
    OpeningSky.THUNDERSTORM -> "thunder"
    OpeningSky.SUNRISE -> "dawn"
    OpeningSky.SUNSET -> "dusk"
    OpeningSky.HIGH_WIND -> "gale"
    OpeningSky.SNOW -> if (isNight) "snownight" else "snowdawn"
    OpeningSky.OTHER -> null
}

enum class OpeningSource { FIXED, RANDOM, AI, REAL_WEATHER, FALLBACK }

data class OpeningSceneConfig(
    val scene: String, val weather: String, val trace: String,
    val sceneSource: OpeningSource, val weatherSource: OpeningSource, val traceSource: OpeningSource,
) : java.io.Serializable

class OpeningSceneResolver(
    private val ai: OpeningAiSource? = null,
    private val weather: OpeningWeatherSource? = null,
    private val random: Random = Random.Default,
) {
    fun resolve(prefs: OpeningPreferences): OpeningSceneConfig {
        val suggestion = if (listOf(prefs.scene, prefs.weather, prefs.trace).any { it.mode == OpeningMode.AI }) {
            available { ai?.current() }
        } else null
        val observed = if (prefs.weather.mode == OpeningMode.REAL_WEATHER) {
            available { weather?.current()?.toOpeningWeatherId() }
        } else null
        val scene = select(prefs.scene, OpeningOptions.scenes, suggestion?.scene)
        val climate = select(prefs.weather, OpeningOptions.weather, suggestion?.weather, observed)
        val trace = select(prefs.trace, OpeningOptions.traces, suggestion?.trace)
        return OpeningSceneConfig(scene.first, climate.first, trace.first, scene.second, climate.second, trace.second)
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
