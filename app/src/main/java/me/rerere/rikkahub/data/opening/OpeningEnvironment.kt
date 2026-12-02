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

    fun withWeather(id: String) = find(id, timeOfDay) ?: entries.firstOrNull { it.weather == id } ?: this
    fun withTimeOfDay(id: String) = find(weather, id) ?: entries.firstOrNull { it.timeOfDay == id } ?: this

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
    val scene: OpeningChoice = OpeningChoice("lodge"),
    val environment: OpeningEnvironment = OpeningEnvironment.AFTER_RAIN_DAY,
    val trace: OpeningChoice = OpeningChoice("draft"),
    val environmentMode: OpeningMode = OpeningMode.RANDOM,
)

// Preserve the old weather choice object (including its source) on disk and in settings.json.
@Serializable
private data class OpeningPreferencesWire(
    val scene: OpeningChoice = OpeningChoice("lodge"),
    val weather: OpeningChoice = OpeningChoice("after_rain"),
    val trace: OpeningChoice = OpeningChoice("draft"),
    val timeOfDay: String? = null,
)

object OpeningPreferencesSerializer : KSerializer<OpeningPreferences> {
    private val wire = OpeningPreferencesWire.serializer()
    override val descriptor = wire.descriptor

    override fun deserialize(decoder: Decoder): OpeningPreferences {
        val value = decoder.decodeSerializableValue(wire)
        val environment = OpeningEnvironment.fromStorage(value.weather.id, value.timeOfDay, OpeningEnvironment.AFTER_RAIN_DAY)
        return OpeningPreferences(value.scene, environment, value.trace, value.weather.mode)
    }

    override fun serialize(encoder: Encoder, value: OpeningPreferences) {
        encoder.encodeSerializableValue(wire, OpeningPreferencesWire(value.scene,
            OpeningChoice(value.environment.weather, value.environmentMode), value.trace, value.environment.timeOfDay))
    }
}
