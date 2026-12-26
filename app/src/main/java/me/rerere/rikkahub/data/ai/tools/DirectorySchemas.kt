package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import java.security.MessageDigest

/** Only contract metadata survives registry rebuilds. No Tool, grant, arguments or results. */
internal class DirectorySchemas {
    private data class Contract(
        val description: String,
        val runtimeKey: String?,
        val schema: InputSchema?,
        val notes: String,
    )

    internal class Document(val version: String, val json: JsonObject) {
        val text = json.toString()
        @Volatile var advertised = false
    }

    private val entries = LinkedHashMap<String, Pair<Contract, Document>>(16, .75f, true)

    // Revalidate against the new registry, including changed schemas on a same-name MCP server.
    // This caches the serialized descriptor, never the executable or its authorization decision.
    @Synchronized
    fun resolve(tool: Tool, schema: InputSchema?, notes: String): Document {
        val contract = Contract(tool.description, tool.runtimeKey, schema, notes)
        entries[tool.name]?.let { (prior, doc) ->
            if (contract == prior) return doc
            entries.remove(tool.name)
        }
        val payload = buildJsonObject {
            put("tool_name", tool.name)
            put("category", toolDirectoryCategory(tool.name))
            put("description", tool.description)
            put("parameters", schema?.let { Json.encodeToJsonElement(InputSchema.serializer(), it) } ?: JsonNull)
            if (notes.isNotBlank()) put("usage_notes", notes)
        }
        val canonical = JsonArray(listOf(JsonPrimitive(tool.runtimeKey), payload)).toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
        val version = buildString(32) {
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xff
                append("0123456789abcdef"[b ushr 4])
                append("0123456789abcdef"[b and 15])
            }
        }
        val doc = Document(version, JsonObject(payload + ("schema_version" to JsonPrimitive(version))))
        if (doc.text.length <= 16_384) {
            entries[tool.name] = contract to doc
            if (entries.size > 24) entries.remove(entries.keys.first())
        }
        return doc
    }

    @Synchronized
    private fun retain(names: Set<String>) {
        entries.keys.retainAll(names)
    }

    companion object {
        private data class Scope(
            val conversation: String,
            val actor: String,
            val project: String?,
            val library: String,
            val workspace: String?,
            val model: String,
            val wake: Boolean,
        )

        private val sessions = LinkedHashMap<Scope, DirectorySchemas>(16, .75f, true)

        @Synchronized
        fun session(
            conversation: String,
            actor: String,
            project: String?,
            library: String,
            workspace: String?,
            model: String,
            names: Set<String>,
            wake: Boolean = false,
        ): DirectorySchemas {
            val key = Scope(conversation, actor, project, library, workspace, model, wake)
            val cache = sessions.getOrPut(key) { DirectorySchemas() }
            if (sessions.size > 16) sessions.remove(sessions.keys.first())
            cache.retain(names)
            return cache
        }

        @Synchronized
        fun endSession(conversation: String) {
            sessions.keys.removeAll { it.conversation == conversation }
        }
    }
}
