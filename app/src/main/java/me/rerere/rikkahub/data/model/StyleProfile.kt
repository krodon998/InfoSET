package me.rerere.rikkahub.data.model

import kotlinx.serialization.Serializable

/**
 * Provider-independent response style. These values shape presentation only; they never change
 * facts, permissions, memory selection, or tool availability.
 */
@Serializable
data class StyleProfile(
    val warmth: Float = 0.7f,
    val directness: Float = 0.7f,
    val enthusiasm: Float = 0.5f,
    val formality: Float = 0.3f,
    val humor: Float = 0.3f,
    val emojiFrequency: Float = 0.2f,
    val verbosity: Float = 0.4f,
    val markdownDensity: Float = 0.3f,
    val relationshipTone: String = "natural",
) {
    fun normalized() = copy(
        warmth = warmth.coerceIn(0f, 1f),
        directness = directness.coerceIn(0f, 1f),
        enthusiasm = enthusiasm.coerceIn(0f, 1f),
        formality = formality.coerceIn(0f, 1f),
        humor = humor.coerceIn(0f, 1f),
        emojiFrequency = emojiFrequency.coerceIn(0f, 1f),
        verbosity = verbosity.coerceIn(0f, 1f),
        markdownDensity = markdownDensity.coerceIn(0f, 1f),
        relationshipTone = relationshipTone.filterNot(Char::isISOControl).trim().take(80).ifBlank { "natural" },
    )
}

/** Nullable fields let each scope override only the traits it owns. */
@Serializable
data class StyleProfileOverride(
    val warmth: Float? = null,
    val directness: Float? = null,
    val enthusiasm: Float? = null,
    val formality: Float? = null,
    val humor: Float? = null,
    val emojiFrequency: Float? = null,
    val verbosity: Float? = null,
    val markdownDensity: Float? = null,
    val relationshipTone: String? = null,
)

data class ResolvedStyleProfile(
    val profile: StyleProfile,
    /** Winning source for every persisted field, exposed by Context Inspector. */
    val sources: Map<String, String>,
)

object StyleProfileResolver {
    fun resolve(
        userDefault: StyleProfile,
        conversationMode: StyleProfileOverride? = null,
        projectOverride: StyleProfileOverride? = null,
        currentTaskOverride: StyleProfileOverride? = null,
    ): ResolvedStyleProfile {
        var resolved = userDefault.normalized()
        val sources = STYLE_FIELDS.associateWith { "user_default" }.toMutableMap()

        fun apply(source: String, override: StyleProfileOverride?) {
            override ?: return
            override.warmth?.let { resolved = resolved.copy(warmth = it); sources["warmth"] = source }
            override.directness?.let { resolved = resolved.copy(directness = it); sources["directness"] = source }
            override.enthusiasm?.let { resolved = resolved.copy(enthusiasm = it); sources["enthusiasm"] = source }
            override.formality?.let { resolved = resolved.copy(formality = it); sources["formality"] = source }
            override.humor?.let { resolved = resolved.copy(humor = it); sources["humor"] = source }
            override.emojiFrequency?.let {
                resolved = resolved.copy(emojiFrequency = it)
                sources["emojiFrequency"] = source
            }
            override.verbosity?.let { resolved = resolved.copy(verbosity = it); sources["verbosity"] = source }
            override.markdownDensity?.let {
                resolved = resolved.copy(markdownDensity = it)
                sources["markdownDensity"] = source
            }
            override.relationshipTone?.let {
                resolved = resolved.copy(relationshipTone = it)
                sources["relationshipTone"] = source
            }
            resolved = resolved.normalized()
        }

        apply("conversation_mode", conversationMode)
        apply("project_override", projectOverride)
        apply("current_task_override", currentTaskOverride)
        return ResolvedStyleProfile(resolved, sources)
    }

    private val STYLE_FIELDS = listOf(
        "warmth",
        "directness",
        "enthusiasm",
        "formality",
        "humor",
        "emojiFrequency",
        "verbosity",
        "markdownDensity",
        "relationshipTone",
    )
}

fun ResolvedStyleProfile.asContextText(): String = buildString {
    appendLine("<style_profile>")
    appendLine("Style affects expression only. It must not alter facts, permissions, memory, or tool decisions.")
    appendLine("warmth=${profile.warmth.contextValue()} source=${sources["warmth"]}")
    appendLine("directness=${profile.directness.contextValue()} source=${sources["directness"]}")
    appendLine("enthusiasm=${profile.enthusiasm.contextValue()} source=${sources["enthusiasm"]}")
    appendLine("formality=${profile.formality.contextValue()} source=${sources["formality"]}")
    appendLine("humor=${profile.humor.contextValue()} source=${sources["humor"]}")
    appendLine("emoji_frequency=${profile.emojiFrequency.contextValue()} source=${sources["emojiFrequency"]}")
    appendLine("verbosity=${profile.verbosity.contextValue()} source=${sources["verbosity"]}")
    appendLine("markdown_density=${profile.markdownDensity.contextValue()} source=${sources["markdownDensity"]}")
    appendLine("relationship_tone=${profile.relationshipTone} source=${sources["relationshipTone"]}")
    append("</style_profile>")
}

private fun Float.contextValue(): String = "%.2f".format(java.util.Locale.ROOT, this)

