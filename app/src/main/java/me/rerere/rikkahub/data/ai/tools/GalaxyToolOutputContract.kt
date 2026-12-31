package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.ui.UIMessagePart

private val forbiddenGalaxyVisualKeys =
    setOf("x", "y", "z", "position", "positions", "coordinate", "coordinates", "center", "radius")

internal fun galaxyToolText(value: JsonElement): UIMessagePart.Text {
    requireNoGalaxyVisualCoordinates(value)
    return UIMessagePart.Text(value.toString())
}

internal fun requireNoGalaxyVisualCoordinates(value: JsonElement) {
    when (value) {
        is JsonObject -> {
            val forbidden = value.keys.filter { it.lowercase() in forbiddenGalaxyVisualKeys }
            require(forbidden.isEmpty()) {
                "Galaxy tool output contains visual coordinate keys: " + forbidden.joinToString()
            }
            value.values.forEach(::requireNoGalaxyVisualCoordinates)
        }
        is JsonArray -> value.forEach(::requireNoGalaxyVisualCoordinates)
        else -> Unit
    }
}
