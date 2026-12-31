package me.rerere.rikkahub.data.ai

import java.security.MessageDigest
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.ProjectContext
import me.rerere.rikkahub.utils.JsonInstant
import kotlin.uuid.Uuid

/** A conservative proof of pure configured developer-source authority. Runtime evidence, tools,
 * modes, project rules and external documents are not eligible for paid keep-warm. */
internal fun chatCacheAuthorizationVersion(
    settings: Settings,
    assistant: Assistant,
    configuration: ContextConfiguration,
    conversationId: Uuid,
    segment: String,
    sharedState: String,
    conversationSystemPrompt: String?,
    workspaceCwd: String?,
    projectContext: ProjectContext?,
): String? {
    if (assistant.modeInjectionIds.isNotEmpty() || assistant.lorebookIds.isNotEmpty() ||
        projectContext != null || !workspaceCwd.isNullOrBlank() || !conversationSystemPrompt.isNullOrBlank()) return null
    val staticTypes = setOf(ContextSlotSourceType.CORE_IDENTITY, ContextSlotSourceType.CORE_BOND,
        ContextSlotSourceType.STYLE_PROFILE)
    if (configuration.previewSlots().any { it.sourceType in staticTypes &&
            (it.scope.once || it.activationCondition.kind != ContextActivationKind.ALWAYS) }) return null
    val digest = MessageDigest.getInstance("SHA-256")
    fun add(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    add(conversationId.toString())
    add(segment)
    add(sharedState)
    add(JsonInstant.encodeToString(Assistant.serializer(), assistant))
    // Exclude history; only current selected prompt configuration can authorize this exact prefix.
    add(JsonInstant.encodeToString(ContextConfiguration.serializer(), configuration.copy(history = emptyList())))
    add(settings.styleProfile.toString())
    add(settings.displaySetting.toString())
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
