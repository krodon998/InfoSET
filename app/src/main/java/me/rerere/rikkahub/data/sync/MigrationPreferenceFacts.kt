package me.rerere.rikkahub.data.sync

import android.content.Context
import kotlinx.serialization.json.*

/** Explicit portable facts. Never bulk-export all SharedPreferences: they can
 * contain device credentials or an execution approval. These records are not
 * active preferences and must not be copied into a new installation's stores. */
internal object MigrationPreferenceFacts {
    private val known = setOf(
        "rikkahub.preferences", "mail_local_trash", "mail_local_favorites", "ordinary-diary",
        "habitat_object_links", "intent-model-v1", "paired-tool-access-v1", "narration-wake",
        "narration-wake-progress-v1", "autonomous-wake-opportunities-v1", "memory-dream-choices",
        "night-dream-schedule-v1", "night-work-notice-v1", "github_memory_sync_checkpoints",
        "life-zip-receipts", "chat_interruption_notices",
    )

    data class Capture(val facts: JsonObject, val inventory: List<MigrationSourceInventory>)

    private fun keyAllowed(store: String, key: String): Boolean = when (store) {
        "rikkahub.preferences" -> key.startsWith("infoset.primaryConversationIdV2.") ||
            key.startsWith("infoset.primaryConversationId.") ||
            key in setOf("infoset.primaryConversationId", "lastConversationId", "colorMode", "amoledDark",
                "settings.recentSearchEntries", "search_page_sort_order", "create_new_conversation_on_start") ||
            key.startsWith("reading.")
        "mail_local_trash" -> key in setOf("ids", "purged")
        // This store's keys are stable letter ids, values are favorite timestamps.
        "mail_local_favorites" -> key.isNotBlank()
        "ordinary-diary" -> key in setOf("dense", "tilt")
        "habitat_object_links" -> key == "private_vault"
        // The device-local approval pin cannot be enabled in the destination;
        // preserve only explicit deny vs prior selection existed, never the pin.
        "intent-model-v1", "paired-tool-access-v1", "narration-wake" -> key.isNotBlank()
        // Scope-limited, typed historical receipts. Do not reactivate them.
        in known -> key.isNotBlank()
        else -> false
    }

    private fun encode(store: String, key: String, value: Any?): JsonElement? {
        if (!keyAllowed(store, key) || value == null) return null
        // These two stores grant authority. Preserve deny/previous intent as
        // historical metadata, never as an active grant or replayable ticket.
        if (store == "intent-model-v1") {
            if (value !is String) return null
            return JsonPrimitive(if (value == "off") "DENIED" else "REAUTHORISE")
        }
        if (store == "paired-tool-access-v1" && key != "initialPartner" ||
            store == "narration-wake") {
            if (value !is Boolean) return null
            return JsonPrimitive(if (value) "REAUTHORISE" else "DENIED")
        }
        if (store == "mail_local_favorites" && value !is Long) return null
        // Worker status may embed arbitrary exception or network response text.
        // Only deterministic checkpoint hashes/typed counters are portable.
        if (store == "github_memory_sync_checkpoints" && value is String &&
            (!value.matches(Regex("[A-Fa-f0-9]{40,64}")) || key.startsWith("status/"))) return null
        // Keep explicit types so a converter cannot confuse Long, Int, Boolean
        // or StringSet. Strings from stores besides known UI/ref/receipt paths
        // are not copied unless a source-specific parser can prove their meaning.
        if (value is String && store !in setOf("rikkahub.preferences", "habitat_object_links",
                "paired-tool-access-v1", "github_memory_sync_checkpoints", "life-zip-receipts",
                "night-dream-schedule-v1", "night-work-notice-v1", "chat_interruption_notices",
                "ordinary-diary", "autonomous-wake-opportunities-v1", "narration-wake-progress-v1")) return null
        // Reject secret-shaped arbitrary names, even in a historically allowed store.
        val folded = key.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (listOf("apikey", "password", "token", "secret", "credential", "authorization", "privatekey")
                .any(folded::contains)) return null
        val (kind, payload) = when (value) {
            is Boolean -> "boolean" to JsonPrimitive(value)
            is Int -> "int" to JsonPrimitive(value)
            is Long -> "long" to JsonPrimitive(value.toString())
            is Float -> "float" to JsonPrimitive(value.toString())
            is String -> "string" to JsonPrimitive(value)
            is Set<*> -> {
                if (value.any { it !is String }) return null
                "string-set" to JsonArray(value.filterIsInstance<String>().sorted().map(::JsonPrimitive))
            }
            else -> return null
        }
        return buildJsonObject { put("kind", kind); put("value", payload) }
    }

    internal fun project(store: String, all: Map<String, *>): Pair<JsonObject, Int> {
        val facts = all.toSortedMap().mapNotNull { (key, value) ->
            encode(store, key, value)?.let { key to it }
        }.toMap()
        return JsonObject(facts) to (all.size - facts.size)
    }

    fun capture(context: Context): Capture {
        val inventory = mutableListOf<MigrationSourceInventory>()
        val stores = buildJsonObject {
            for (store in known.sorted()) {
                val all = context.getSharedPreferences(store, Context.MODE_PRIVATE).all
                val (facts, rejected) = project(store, all)
                put(store, facts)
                inventory += MigrationSourceInventory("preferences/$store",
                    if (rejected > 0) MigrationCaptureState.BLOCKED
                    else if (all.isEmpty()) MigrationCaptureState.ABSENT else MigrationCaptureState.CAPTURED,
                    all.size.toLong(), reason = if (rejected > 0) "UNCLASSIFIED_PREFERENCE_VALUES:$rejected" else null)
            }
        }
        return Capture(stores, inventory)
    }
}
