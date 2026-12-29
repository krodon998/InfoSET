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

    /** Stable old business identifiers, not arbitrary serialized objects or
     * credentials. Unknown shapes are blocked, never silently normalized away. */
    private fun actor(value: String): Boolean = runCatching {
        java.util.UUID.fromString(value).toString() == value
    }.getOrDefault(false)
    private fun library(value: String): Boolean = value == "__global__" || actor(value)
    private fun safeRef(value: String): Boolean =
        value.isNotBlank() && value.length <= 2048 && value.none { it.isISOControl() }
    private fun date(value: String): Boolean = runCatching {
        java.time.LocalDate.parse(value).toString() == value
    }.getOrDefault(false)
    private fun text(value: Any?, limit: Int = 256): Boolean =
        value is String && value.length <= limit && value.none { it.isISOControl() }

    private val dreamOperations = setOf("rewrite", "merge", "move", "retag", "retire", "provenance", "assign")
    private val wakeCounters = setOf("steps", "calls", "completed", "failures")
    private val interruptionCodes = setOf("interrupted", "interrupted_before_dispatch", "submitted",
        "cancel_requested", "cancelled", "failed")

    private fun valid(store: String, key: String, value: Any?): Boolean {
        if (!safeRef(key) || value == null) return false
        val pieces = key.split('/')
        return when (store) {
            "rikkahub.preferences" -> when {
                key == "infoset.primaryConversationId" || key == "lastConversationId" ->
                    value is String && (value.isEmpty() || actor(value))
                key.startsWith("infoset.primaryConversationIdV2.") || key.startsWith("infoset.primaryConversationId.") ->
                    actor(key.substringAfterLast('.')) && value is String && (value.isEmpty() || actor(value))
                key in setOf("amoledDark", "create_new_conversation_on_start") -> value is Boolean
                key == "colorMode" -> value is String && value in setOf("SYSTEM", "LIGHT", "DARK")
                key == "search_page_sort_order" -> value is String && value in setOf("NEWEST_FIRST", "OLDEST_FIRST", "RELEVANCE")
                key == "settings.recentSearchEntries" -> value is String && value.length <= 64 * 1024 &&
                    value.split('|').all { it.isEmpty() || safeRef(it) }
                key in setOf("reading.typeface", "reading.transition", "reading.meter") -> text(value)
                key.startsWith("reading.effect.") -> safeRef(key.removePrefix("reading.effect.")) &&
                    value is String && value.toIntOrNull()?.let { it in 0..11 } == true
                else -> false
            }
            "mail_local_trash" -> key in setOf("ids", "purged") && value is Set<*> &&
                value.all { it is String && safeRef(it) }
            "mail_local_favorites" -> value is Long && value >= 0
            "ordinary-diary" -> key in setOf("dense", "tilt") && value is Boolean
            "habitat_object_links" -> key == "private_vault" && value is String && actor(value)
            "intent-model-v1" -> actor(key) && value is String &&
                (value == "off" || (actor(value.substringBefore(':')) && value.substringAfter(':', "").isNotBlank()))
            "paired-tool-access-v1" -> if (key == "initialPartner") value is String && actor(value)
                else actor(key) && value is Boolean
            "narration-wake" -> actor(key) && value is Boolean
            "narration-wake-progress-v1" -> pieces.size == 3 && actor(pieces[0]) && safeRef(pieces[1]) &&
                pieces[2] in wakeCounters && value is Int && value >= 0
            "autonomous-wake-opportunities-v1" -> pieces.size in 2..3 && actor(pieces[0]) && when {
                pieces.size == 2 && pieces[1] == "day" -> value is String && date(value)
                pieces[1] == "count" -> value is Int && value >= 0 &&
                    (pieces.size == 2 || date(pieces[2]))
                pieces.size == 3 && pieces[1] == "night" -> date(pieces[2]) && value is String && value in setOf("NEW", "SHARED")
                else -> false
            }
            "memory-dream-choices" -> when {
                pieces.size == 3 && pieces[0] == "op" && library(pieces[1]) && pieces[2] in dreamOperations -> value is Boolean
                pieces.size == 3 && pieces[0] == "until" && library(pieces[1]) && pieces[2] in dreamOperations -> value is Long
                pieces.size == 2 && pieces[0] == "delete" && library(pieces[1]) -> value is Boolean
                else -> library(key) && value is Boolean
            }
            "night-dream-schedule-v1" -> safeRef(key.substringBeforeLast('/', "")) && when (pieces.last()) {
                "start" -> value is Int && value in 20..23
                "start-minute", "end-minute" -> value is Int && value in 0..1439
                "finished" -> value is String && date(value)
                else -> false
            }
            "night-work-notice-v1" -> safeRef(key.substringBeforeLast('/', "")) && when (pieces.last()) {
                "work" -> value is String && date(value)
                "sent" -> value is String && date(value.substringBefore('/')) &&
                    value.substringAfter('/', "") in setOf("COMPLETED", "FAILED")
                else -> false
            }
            "github_memory_sync_checkpoints" -> !key.startsWith("status/") &&
                value is String && value.matches(Regex("[A-Fa-f0-9]{40,64}"))
            "life-zip-receipts" -> actor(key) && value is String && value.length <= 64 * 1024 &&
                value.split(',').all { it.isEmpty() || safeRef(it) }
            "chat_interruption_notices" -> actor(key) && value is String && value.length <= 128 * 1024 &&
                value.lineSequence().filter { it.isNotEmpty() }.all { line ->
                    val parts = line.split('/')
                    parts.size == 3 && actor(parts[0]) && (parts[1] == "null" || safeRef(parts[1])) &&
                        parts[2] in interruptionCodes
                }
            else -> false
        }
    }

    private fun encode(store: String, key: String, value: Any?): JsonElement? {
        if (!valid(store, key, value)) return null
        // Persist explicit deny, not device approval pins or live capabilities.
        if (store == "intent-model-v1") return JsonPrimitive(if (value == "off") "DENIED" else "REAUTHORISE")
        if ((store == "paired-tool-access-v1" && key != "initialPartner") || store == "narration-wake") {
            return JsonPrimitive(if (value == true) "REAUTHORISE" else "DENIED")
        }
        val (kind, payload) = when (value) {
            is Boolean -> "boolean" to JsonPrimitive(value)
            is Int -> "int" to JsonPrimitive(value)
            is Long -> "long" to JsonPrimitive(value.toString())
            is String -> "string" to JsonPrimitive(value)
            is Set<*> -> "string-set" to JsonArray(value.filterIsInstance<String>().sorted().map(::JsonPrimitive))
            else -> return null
        }
        return buildJsonObject {
            put("kind", kind); put("value", payload)
            // Old memory dream library key is inverted (true means disabled);
            // operation/delete keys use positive enable. Record the old raw fact
            // plus explicit deny/reauthorisation, never activate a new scheduler.
            if (store == "memory-dream-choices" && value is Boolean) {
                val enabled = if (library(key)) !value else value
                put("activation", if (enabled) "REAUTHORISE" else "DENIED")
            }
            if (store == "paired-tool-access-v1" && key == "initialPartner")
                put("activation", "HISTORICAL_ONLY_NO_DEFAULT_GRANT")
        }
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
