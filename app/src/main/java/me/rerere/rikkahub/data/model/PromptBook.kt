package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

/** Owned by one Assistant. Missing entries always follow the live task default. */
@Serializable
data class PromptBook(
    val values: Map<String, String> = emptyMap(),
    val revision: Long = 0,
    val history: List<Map<String, String>> = emptyList(),
    val presets: Map<String, Map<String, String>> = emptyMap(),
) {
    fun edit(key: String, value: String?) = replace(
        if (value == null) values - key else {
            require(value.isNotBlank() && value.length <= 64000)
            values + (key to value)
        }
    )
    fun restore() = copy(values = history.first(), history = history.drop(1), revision = revision + 1)
    fun applyPreset(name: String) = replace(presets.getValue(name))
    fun save(name: String): PromptBook {
        require(name.isNotBlank() && name.length <= 48 && name !in presets && presets.size < 16)
        return copy(presets = presets + (name to values), revision = revision + 1)
    }
    fun forget(name: String) = copy(presets = presets - name, revision = revision + 1)

    private fun replace(next: Map<String, String>) = if (values == next) this else copy(
        values = next, revision = revision + 1, history = (listOf(values) + history).take(6)
    )
}
