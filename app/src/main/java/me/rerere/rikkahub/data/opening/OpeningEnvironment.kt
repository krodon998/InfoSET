package me.rerere.rikkahub.data.opening

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** The order also defines the first available choice after a manual edit. */
enum class OpeningEnvironment(val weather: String, val timeOfDay: String) {
    CLEAR_DAY("clear", "day"),
    CLEAR_DUSK("clear", "dusk"),
    AFTER_RAIN_DAY("after_rain", "day"),
    DOWNPOUR_NIGHT("downpour", "night"),
    SNOW_DAY("snow", "day"),
    SNOW_DUSK("snow", "dusk"),
    SNOW_NIGHT("snow", "night");

    fun withWeather(id: String, allowed: List<OpeningEnvironment> = entries) =
        allowed.firstOrNull { it.weather == id && it.timeOfDay == timeOfDay }
            ?: allowed.firstOrNull { it.weather == id } ?: this
    fun withTimeOfDay(id: String, allowed: List<OpeningEnvironment> = entries) =
        allowed.firstOrNull { it.timeOfDay == id && it.weather == weather }
            ?: allowed.firstOrNull { it.timeOfDay == id } ?: this

    companion object {
        fun find(weather: String?, timeOfDay: String?) =
            entries.firstOrNull { it.weather == weather && it.timeOfDay == timeOfDay }

        fun fromStorage(weather: String, timeOfDay: String?, fallback: OpeningEnvironment): OpeningEnvironment =
            when (weather) {
                "sunbreak", "sunshower" -> AFTER_RAIN_DAY
                "thunder", "downpour" -> DOWNPOUR_NIGHT
                "dawn" -> CLEAR_DAY
                "dusk" -> CLEAR_DUSK
                "snowdawn" -> SNOW_DAY
                "snownight" -> SNOW_NIGHT
                "gale" -> fallback
                else -> find(weather, timeOfDay) ?: fallback.withWeather(weather)
            }
    }
}

@Serializable(with = OpeningPreferencesSerializer::class)
data class OpeningPreferences(
    val scene: OpeningChoice = OpeningChoice("villa"),
    val environment: OpeningEnvironment = OpeningEnvironment.AFTER_RAIN_DAY,
    val environmentMode: OpeningMode = OpeningMode.RANDOM,
    val displayFrequency: OpeningDisplayFrequency = OpeningDisplayFrequency.EVERY_TIME,
    val directMode: OpeningDestination? = null,
)

@Serializable
enum class OpeningDestination { SOFTWARE, OS, WORLD }

@Serializable
enum class OpeningDisplayFrequency { EVERY_TIME, DAILY_FIRST, NEVER }

internal fun shouldShowOpening(
    frequency: OpeningDisplayFrequency,
    lastShownDate: String?,
    today: String,
): Boolean = when (frequency) {
    OpeningDisplayFrequency.EVERY_TIME -> true
    OpeningDisplayFrequency.DAILY_FIRST -> lastShownDate != today
    OpeningDisplayFrequency.NEVER -> false
}

// Preserve the old weather choice object (including its source) on disk and in settings.json.
@Serializable
private data class OpeningPreferencesWire(
    val scene: OpeningChoice = OpeningChoice("villa"),
    val weather: OpeningChoice = OpeningChoice("after_rain"),
    val timeOfDay: String? = null,
    val displayFrequency: OpeningDisplayFrequency = OpeningDisplayFrequency.EVERY_TIME,
    val directMode: OpeningDestination? = null,
    // Older archives included an independently selected desk detail. Read and discard it.
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val trace: kotlinx.serialization.json.JsonElement? = null,
)

object OpeningPreferencesSerializer : KSerializer<OpeningPreferences> {
    private val wire = OpeningPreferencesWire.serializer()
    override val descriptor = wire.descriptor

    override fun deserialize(decoder: Decoder): OpeningPreferences {
        val value = decoder.decodeSerializableValue(wire)
        val environment = OpeningEnvironment.fromStorage(value.weather.id, value.timeOfDay, OpeningEnvironment.AFTER_RAIN_DAY)
        val destination = value.directMode ?: OpeningDestination.SOFTWARE.takeIf { value.displayFrequency == OpeningDisplayFrequency.NEVER }
        return OpeningPreferences(value.scene, environment, value.weather.mode, value.displayFrequency, destination)
    }

    override fun serialize(encoder: Encoder, value: OpeningPreferences) {
        encoder.encodeSerializableValue(wire, OpeningPreferencesWire(
            value.scene,
            OpeningChoice(value.environment.weather, value.environmentMode),
            value.environment.timeOfDay,
            value.displayFrequency,
            value.directMode,
        ))
    }
}
