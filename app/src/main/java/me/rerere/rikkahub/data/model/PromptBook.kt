package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

/** Owned by one Assistant. Missing entries always follow the live task default. */
@Serializable
data class PromptBook(
    val values: Map<String, String> = emptyMap(),
    val revision: Long = 0,
    val history: List<Map<String, String>> = emptyList(),
    val presets: Map<String, Map<String, String>> = emptyMap(),
    val activePreset: String? = null,
) {
    fun edit(key: String, value: String?) = replace(
        if (value == null) values - key else {
            require(value.isNotBlank() && value.length <= 64000)
            values + (key to value)
        }
    )
    fun restore(): PromptBook {
        if (history.isEmpty()) return this
        return copy(values = history.first(), history = history.drop(1), revision = revision + 1, activePreset = null)
    }
    fun applyPreset(name: String): PromptBook {
        val next = presets.getValue(name)
        if (activePreset == name && values == next) return this
        return copy(values = next, activePreset = name, revision = revision + 1,
            history = if (values == next) history else (listOf(values) + history).take(6))
    }
    fun save(name: String): PromptBook {
        require(name.isNotBlank() && name.length <= 48 && name !in presets && presets.size < 16)
        return copy(presets = presets + (name to values), activePreset = name, revision = revision + 1)
    }
    fun forget(name: String) = copy(presets = presets - name,
        activePreset = activePreset.takeUnless { it == name }, revision = revision + 1)
    fun rename(old: String, name: String): PromptBook {
        require(old in presets && name.isNotBlank() && name.length <= 48 && (name == old || name !in presets))
        if (old == name) return this
        return copy(presets = presets.mapKeys { if (it.key == old) name else it.key },
            activePreset = if (activePreset == old) name else activePreset, revision = revision + 1)
    }

    private fun replace(next: Map<String, String>) = if (values == next) this else copy(
        values = next, revision = revision + 1, history = (listOf(values) + history).take(6),
        // A saved preset is an immutable named snapshot; editing its applied working copy
        // does not silently rewrite the saved source. Explicit save creates a new snapshot.
        activePreset = null
    )
}
