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
    // Saving captures a named snapshot; explicitly applying chooses it for editable use.
    // Old records remain snapshots until a preset is explicitly selected.
    val activePresetEditing: Boolean = false,
    // Null means the whole book. The scoped editors set only their own task keys.
    val activePresetScope: Set<String>? = null,
) {
    fun edit(key: String, value: String?): PromptBook {
        val next = if (value == null) values - key else {
            require(value.isNotBlank() && value.length <= 64000)
            values + (key to value)
        }
        if (values == next) return this
        val selected = activePreset?.takeIf { activePresetEditing && it in presets }
        val inside = activePresetScope?.contains(key) != false
        val updated = if (selected != null && inside) {
            val previous = presets.getValue(selected)
            val changed = if (value == null) previous - key else previous + (key to value)
            presets + (selected to changed)
        } else presets
        // An edit outside the selected scope cannot mutate a preset's copies of other tasks.
        return copy(values = next, presets = updated, revision = revision + 1,
            history = (listOf(values) + history).take(6),
            activePreset = selected, activePresetEditing = selected != null,
            activePresetScope = activePresetScope.takeIf { selected != null })
    }

    /** Task-prompt editing no longer manages presets. Preserve legacy snapshots and live values. */
    fun editStandalone(key: String, value: String?): PromptBook {
        if (values[key] == value) return this
        return copy(activePreset = null, activePresetEditing = false, activePresetScope = null).edit(key, value)
    }

    fun restore(keys: Set<String>? = null): PromptBook {
        if (history.isEmpty()) return this
        return copy(values = overlay(history.first(), keys), history = history.drop(1),
            revision = revision + 1, activePreset = null, activePresetEditing = false,
            activePresetScope = null)
    }

    fun isApplied(name: String, keys: Set<String>? = null): Boolean =
        activePreset == name && activePresetEditing && activePresetScope == keys

    fun applyPreset(name: String, keys: Set<String>? = null): PromptBook {
        val next = overlay(presets.getValue(name), keys)
        if (isApplied(name, keys) && values == next) return this
        return copy(values = next, activePreset = name, activePresetEditing = true, activePresetScope = keys,
            revision = revision + 1,
            history = if (values == next) history else (listOf(values) + history).take(6))
    }

    fun save(name: String, keys: Set<String>? = null): PromptBook {
        require(name.isNotBlank() && name.length <= 48 && name !in presets && presets.size < 16)
        return copy(presets = presets + (name to values), activePreset = name,
            activePresetEditing = false, activePresetScope = keys, revision = revision + 1)
    }

    fun forget(name: String): PromptBook {
        val removingActive = activePreset == name
        return copy(presets = presets - name, activePreset = activePreset.takeUnless { removingActive },
            activePresetEditing = activePresetEditing && !removingActive,
            activePresetScope = activePresetScope.takeUnless { removingActive }, revision = revision + 1)
    }

    fun rename(old: String, name: String): PromptBook {
        require(old in presets && name.isNotBlank() && name.length <= 48 && (name == old || name !in presets))
        if (old == name) return this
        return copy(presets = presets.mapKeys { if (it.key == old) name else it.key },
            activePreset = if (activePreset == old) name else activePreset, revision = revision + 1)
    }

    private fun overlay(source: Map<String, String>, keys: Set<String>?): Map<String, String> =
        if (keys == null) source else values.filterKeys { it !in keys } + source.filterKeys { it in keys }
}
