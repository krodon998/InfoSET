package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.vault.*

internal fun vaultActorTools(home: DaddyHomeRepository, brain: VaultBrain?, context: suspend () -> String,
    written: (PrivateVaultRef) -> Unit): List<Tool> {
    brain ?: return emptyList()
    val read = VaultActorSession.reading.value
    val write = VaultActorSession.writing.value
    return buildList {
        if (read?.binding == brain.binding) add(Tool("infoset_vault_read", "Read the owner-authorized record in the private model session. Send no arguments.",
            parameters = { InputSchema.Obj(JsonObject(emptyMap())) }, execute = { args ->
                val status = if ((args as? JsonObject)?.isEmpty() == true)
                    VaultActorSession.perform(home, brain, null, context, written) else "私密操作暂不可用"
                listOf(UIMessagePart.Text(status))
            }))
        if (VaultOrganizer.current.value?.lease?.binding == brain.binding) add(Tool("infoset_vault_organize",
            "Organize one authorized Vault entry in a private session. Supply only the change type. Use the record body only when independently authorized.",
            parameters = { InputSchema.Obj(buildJsonObject {
                put("change", buildJsonObject { put("type", "string")
                    put("enum", JsonArray(VaultMetadataChange.entries.map { JsonPrimitive(it.name.lowercase()) })) })
                put("use_authorized_body", buildJsonObject { put("type", "boolean") })
            }, listOf("change")) }, execute = { args ->
                val input = args as? JsonObject
                val body = input?.get("use_authorized_body")
                val valid = input != null && input.keys.all { it == "change" || it == "use_authorized_body" } &&
                    (body == null || (body is JsonPrimitive && !body.isString && body.booleanOrNull != null))
                val change = VaultMetadataChange.entries.find { valid &&
                    (input?.get("change") as? JsonPrimitive)?.content == it.name.lowercase() }
                val status = change?.let { VaultOrganizer.organize(home, brain, it, body == JsonPrimitive(true)) } ?: "私密操作暂不可用"
                listOf(UIMessagePart.Text(status))
            }))
        if (write?.binding == brain.binding) add(Tool("infoset_vault_append",
            "Write a private Aire journal, handoff, or intent using a separate private generation. Set use_authorized_record only to draw on the separately authorized record. Never put a draft in chat or in arguments.",
            parameters = { InputSchema.Obj(buildJsonObject {
                put("kind", buildJsonObject { put("type", "string")
                    put("enum", JsonArray(VaultRecordKind.entries.map { JsonPrimitive(it.name.lowercase()) })) })
                put("use_authorized_record", buildJsonObject { put("type", "boolean") })
            }, listOf("kind")) }, execute = { args ->
                val obj = args as? JsonObject
                val include = obj?.get("use_authorized_record")
                val valid = obj != null && obj.keys.all { it == "kind" || it == "use_authorized_record" } &&
                    (include == null || (include is JsonPrimitive && !include.isString && include.booleanOrNull != null))
                val kind = VaultRecordKind.entries.find { valid && (obj?.get("kind") as? JsonPrimitive)?.content == it.name.lowercase() }
                val status = kind?.let { VaultActorSession.perform(home, brain, it, context, written,
                    include == JsonPrimitive(true)) } ?: "私密操作暂不可用"
                listOf(UIMessagePart.Text(status))
            }))
    }
}
