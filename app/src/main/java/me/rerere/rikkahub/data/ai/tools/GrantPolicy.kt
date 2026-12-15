package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

@Serializable
internal data class GrantTarget(val tool: String, val action: String, val scope: String)

@Serializable
internal data class GrantKey(
    val actor: String,
    val project: String?,
    val library: String,
    val target: GrantTarget,
    val session: String? = null,
)

internal val confirmEveryTime =
    setOf("delete", "purge", "send", "publish", "pay", "payment", "transfer", "remove", "destroy", "wipe")

internal fun grantTarget(name: String, raw: JsonElement): GrantTarget? = runCatching {
    val args = raw.jsonObject
    fun field(key: String) = args[key]?.jsonPrimitive?.contentOrNull
    if (name == "infoset_tool_directory") {
        val target = field("tool_name") ?: return null
        if (field("action") != "execute" || target == name) return null
        // Match toolDirectoryTool.selected for zero-argument tools. Explicit null is never an object.
        return grantTarget(target, args["arguments"] ?: JsonObject(emptyMap()))
    }
    val action = field("action")
    if (danger(name, raw)) return null
    val op = when (name) {
        "infoset_source_migration" -> action?.takeIf { it in setOf("register_object", "import_document") }
        "memory_atom_write" -> action?.takeIf { it in setOf("create", "update") }
        "memory_atom_provenance" -> action?.takeIf { it in setOf("read", "edit") }
        "memory_atom_batch" -> if (args.keys == setOf("patches")) "update" else null
        "memory_atom_commit" -> if (action == "commit") "commit" else null
        "memory_graph_projection" -> if (action == null) "project" else null
        "memory_atom_revision" -> if (action == null &&
            args["restore"]?.jsonPrimitive?.booleanOrNull != true) {
            "read"
        } else {
            null
        }
        "memory_atom_read", "memory_atom_find", "conversation_read", "memory_atom_receipt" -> if (action ==
            null) {
            "read"
        } else {
            null
        }
        "memory_recall", "memory_vector_recall" -> if (action == null) "recall" else null
        "conversation_search", "recent_chats" -> if (action == null) "search" else null
        "github_project_files" -> action?.takeIf {
            it in
                setOf("branches", "list", "search", "read", "history", "compare", "duplicates")
        }
        else -> null
    } ?: return null
    val scope = when (name) {
        "infoset_source_migration" -> {
            fun safe(key: String): String? = (args[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.takeIf { it.isNotBlank() && it.none { c -> c.isISOControl() } }
            val binding = safe("binding_id") ?: return null
            val path = safe("path") ?: return null
            if (path.startsWith("/") || path.split('/').any { it == ".." || it == "." || it.isEmpty() }) return null
            // Bind grants to the precise source and destination. No inherited move, rollback or replacement.
            if ("object_id" in args || "target_kind" in args && safe("target_kind") != "document") return null
            "source:" + JsonArray(listOf(binding, path, safe("revision").orEmpty()).map(::JsonPrimitive))
        }
        "conversation_read" -> "conversation:" + (field("conversation_id")?.takeIf { it.isNotBlank() } ?: return null)
        "conversation_search", "recent_chats" -> "own_archive"
        "github_project_files" -> "binding:" + (field("bindingId") ?: return null)
        "memory_atom_provenance" -> field("scope") ?: "library"
        else -> "library"
    }
    GrantTarget(name, op, scope)
}.getOrNull()

internal fun danger(name: String, raw: JsonElement): Boolean = runCatching {
    val action = raw.jsonObject["action"]?.jsonPrimitive?.contentOrNull.orEmpty().lowercase()
    (name == "memory_atom_revision" && raw.jsonObject["restore"]?.jsonPrimitive?.booleanOrNull == true) ||
        listOf(action, name.lowercase()).any { value ->
            value.split('_', '-', '.').any { it in confirmEveryTime }
        }
}.getOrDefault(true)
