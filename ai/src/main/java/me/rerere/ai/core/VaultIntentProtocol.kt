package me.rerere.ai.core

import kotlinx.serialization.json.*

const val VAULT_INTENT = "infoset_vault_intent"
const val INTENT_PAGE_SIZE = 20
val privateIntentActions = setOf("review", "handoff_review", "work", "handoff_work")
val privateIntentNext = listOf("CONTINUE", "CHECK_LINK", "WAIT", "FOLLOW_UP", "NO_ACTION")
val intentActions = listOf("list", "status", "update", "complete", "reopen", "archive", "restore", "undo",
    "deduplicate", "promote", "link", "unlink", "batch",
    "handoff_list", "handoff_archive", "handoff_restore") + privateIntentActions
val intentStates = listOf("PENDING", "IN_PROGRESS", "DONE", "DISMISSED", "SUPERSEDED")
val intentPriorities = listOf("LOW", "NORMAL", "HIGH", "URGENT")
val intentTriggers = listOf("MANUAL", "NEXT_WAKE", "AT_TIME", "OBJECT_CHANGED", "ON_DEADLINE")
val intentBulkActions = listOf("update", "archive", "restore", "undo")
val intentPlanFields = setOf("intentState", "priority", "trigger", "triggerAt", "dueAt", "object_ref")
private val intentRef = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val publicTaskId = Regex("[A-Za-z0-9._:-]{1,128}")
private val objectKey = Regex("infoset[.][a-z][a-z0-9_.-]{0,63}/[a-zA-Z0-9_.-]{1,64}/[A-Za-z0-9._:-]{1,128}")
private val assignment = setOf("ref", "version")
private val listFields = setOf("action", "after", "limit", "archived", "linked", "dueBefore", "wakeAt", "duplicatesOnly",
    "intentState", "priority", "trigger", "object_ref")
private const val LAST_MILLIS = 253402300799999L

private fun JsonObject.stringValue(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.integerValue(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
private fun JsonObject.flag(key: String) = this[key] == JsonPrimitive(true) || this[key] == JsonPrimitive(false)
private fun JsonObject.ref(key: String) = stringValue(key)?.matches(intentRef) == true
private fun JsonObject.stamp(key: String, min: Long = 1) = (integerValue(key) ?: -1) in min..LAST_MILLIS
private fun JsonObject.revision() = ref("ref") && (integerValue("version") ?: 0) > 0

private fun JsonObject.validFields(clear: Boolean): Boolean = keys.all {
    when (it) {
        "intentState" -> stringValue(it) in intentStates
        "priority" -> stringValue(it) in intentPriorities
        "trigger" -> stringValue(it) in intentTriggers
        "triggerAt", "dueAt" -> stamp(it, if (clear) 0 else 1)
        "object_ref" -> stringValue(it)?.let { key -> (clear && key.isEmpty()) || objectKey.matches(key) } == true
        else -> true
    }
}

/** Only a deliberate promotion can supply a separate, public title. No body, source or actor input. */
fun validIntentArguments(args: JsonObject): Boolean = with(args) {
    val action = stringValue("action") ?: return false
    if (action !in intentActions || !validFields(action == "update" || action == "batch")) return false
    if (action in privateIntentActions) {
        if (action.endsWith("work") || "ref" in this || "version" in this)
            return keys == assignment + "action" && revision()
        val listAction = if (action == "review") "list" else "handoff_list"
        return validIntentArguments(JsonObject(this + ("action" to JsonPrimitive(listAction))))
    }
    if (action == "handoff_list") {
        return keys.all { it in setOf("action", "after", "limit", "archived") } &&
            ("after" !in keys || ref("after")) && ("archived" !in keys || flag("archived")) &&
            ("limit" !in keys || (integerValue("limit") ?: 0) in 1L..INTENT_PAGE_SIZE.toLong())
    }
    if (action == "list") {
        return keys.all { it in listFields } && ("after" !in keys || ref("after")) &&
            ("limit" !in keys || (integerValue("limit") ?: 0) in 1L..INTENT_PAGE_SIZE.toLong()) &&
            ("dueBefore" !in keys || stamp("dueBefore")) && ("wakeAt" !in keys || stamp("wakeAt")) &&
            listOf("archived", "linked", "duplicatesOnly").all { it !in keys || flag(it) }
    }
    val base = assignment + "action"
    fun patch(extra: Set<String>) = extra.isNotEmpty() && extra.all { it in intentPlanFields }
    if (action == "batch") {
        val operation = stringValue("operation") ?: return false
        val items = get("items") as? JsonArray ?: return false
        val extra = keys - setOf("action", "operation", "items")
        return operation in intentBulkActions && (if (operation == "update") patch(extra) else extra.isEmpty()) &&
            items.size in 1..INTENT_PAGE_SIZE && items.all { it is JsonObject && it.keys == assignment && it.revision() } &&
            items.map { it.jsonObject.stringValue("ref")?.lowercase() }.distinct().size == items.size
    }
    if (action == "status") return keys == setOf("action", "ref") && ref("ref")
    if (!revision()) return false
    when (action) {
        "link" -> keys == base + "taskId" && stringValue("taskId")?.matches(publicTaskId) == true
        "promote" -> keys == base || (keys == base + "publicTitle" && stringValue("publicTitle")?.let { title ->
            title.length in 1..160 && title.isNotBlank() && title.none(Char::isISOControl)
        } == true)
        "deduplicate" -> keys == base + "keepRef" && ref("keepRef") &&
            !stringValue("keepRef").equals(stringValue("ref"), ignoreCase = true)
        "update" -> patch(keys - base)
        else -> keys == base
    }
}

private val rowFields = setOf("ref", "version", "state", "createdAt", "archived", "canUndo",
    "receipt", "duplicateOf", "promotionPending") + intentPlanFields
private val failures = setOf("STALE_VERSION", "CONFLICT", "NOT_FOUND", "INVALID_PLAN", "VERIFY_STATUS")
private fun JsonObject.validItem(input: JsonObject?, errors: Boolean): Boolean {
    if (!ref("ref") || input != null && get("ref") != input["ref"]) return false
    if ("code" in keys) return errors && keys == setOf("ref", "code") && stringValue("code") in failures
    if (!revision() || !validFields(false)) return false
    if ("createdAt" in keys && !stamp("createdAt")) return false
    if (listOf("archived", "canUndo", "promotionPending").any { it in keys && !flag(it) }) return false
    if (listOf("receipt", "duplicateOf").any { it in keys && !ref(it) }) return false
    val extra = keys - rowFields
    val state = stringValue("state")
    if (state == "UNLINKED") return extra.isEmpty()
    if (stringValue("taskId")?.matches(publicTaskId) != true) return false
    if (input?.containsKey("taskId") == true && input["taskId"] != get("taskId")) return false
    if (state in setOf("ARCHIVED", "DELETED", "UNAVAILABLE", "OCCURRENCE_CHANGED")) return extra == setOf("taskId")
    if (state !in setOf("PENDING", "IN_PROGRESS", "DONE")) return false
    val total = integerValue("totalSteps") ?: return false
    val done = integerValue("completedSteps") ?: return false
    return total in 1L..Int.MAX_VALUE.toLong() && done in 0L..total &&
        extra == setOf("taskId", "completedSteps", "totalSteps")
}

private fun JsonObject.handoffItem(input: JsonObject?): Boolean {
    if (!ref("ref") || input != null && get("ref") != input["ref"]) return false
    if ("code" in keys) return input != null && keys == setOf("ref", "code") && stringValue("code") in failures
    if (!revision() || !stamp("createdAt") || !flag("archived") || stringValue("kind") != "handoff") return false
    if (keys - setOf("ref", "version", "kind", "createdAt", "archived", "receipt") != emptySet<String>()) return false
    if ("receipt" in keys && !ref("receipt")) return false
    return input == null || get("archived") == JsonPrimitive(input.stringValue("action") == "handoff_archive")
}

// Only ID/version and a closed set of control values may survive the private model call.
// No generated prose, errors, titles or work products ever enter the main provider turn.
private val reviewFailures = setOf("PRIVATE_MODEL_REQUIRED", "PRIVATE_MODEL_CHANGED", "PRIVATE_MODEL_UNAVAILABLE",
    "PRIVATE_ACCESS_DENIED", "INVALID_PRIVATE_REPLY", "STALE_VERSION", "NOT_FOUND", "CONFLICT",
    "LOCAL_RECORD_UNAVAILABLE", "VERIFY_STATUS")

private fun JsonObject.checkedReview(input: JsonObject): Boolean {
    val action = input.stringValue("action") ?: return false
    if ("code" in this) return keys == setOf("code") && stringValue("code") in reviewFailures
    val handoff = action.startsWith("handoff_")
    fun valid(row: JsonObject): Boolean {
        if (!row.revision() || row.stringValue("kind") != (if (handoff) "handoff" else "intent")) return false
        if (row.stringValue("nextAction") !in privateIntentNext ||
            row.stringValue("suggestedPriority") !in intentPriorities) return false
        val extra = row.keys - setOf("ref", "version", "kind", "nextAction", "suggestedPriority")
        if (action == "handoff_work") {
            if (extra != setOf("intentRef", "intentVersion") || !row.ref("intentRef") ||
                (row.integerValue("intentVersion") ?: 0L) <= 0L) return false
        } else if (action == "work") {
            if (extra != setOf("receipt") || !row.ref("receipt")) return false
        } else if (extra.isNotEmpty()) return false
        return true
    }
    if ("ref" in input) {
        val prior = input.integerValue("version") ?: return false
        val expected = if (action == "work") prior + 1L else prior
        return valid(this) && this["ref"] == input["ref"] && integerValue("version") == expected
    }
    val items = this["items"] as? JsonArray ?: return false
    if (!flag("hasMore") || (integerValue("total") ?: -1L) !in items.size.toLong()..Int.MAX_VALUE.toLong() ||
        items.size > (input.integerValue("limit") ?: INTENT_PAGE_SIZE.toLong())) return false
    var last = input.stringValue("after")?.lowercase().orEmpty()
    for (item in items) {
        if (item !is JsonObject || !valid(item)) return false
        val id = item.stringValue("ref")!!.lowercase()
        if (id <= last) return false
        last = id
    }
    val base = setOf("items", "total", "hasMore")
    return if (this["hasMore"] == JsonPrimitive(true))
        keys == base + "next" && items.isNotEmpty() && stringValue("next") == last
    else keys == base
}

/** Check every nested field before granting a single transient step. Never forward arbitrary tool text. */
internal fun checkedIntentReceipt(input: JsonObject, text: String): JsonObject? {
    if (text.length > 32768 || !validIntentArguments(input)) return null
    val result = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
    val action = input.stringValue("action")
    if (action in privateIntentActions) return result.takeIf { it.checkedReview(input) }
    if (action == "handoff_archive" || action == "handoff_restore") return result.takeIf { it.handoffItem(input) }
    if (action != "list" && action != "batch" && action != "handoff_list") return result.takeIf { it.validItem(input, errors = true) }
    val rows = result["items"] as? JsonArray ?: return null
    if (rows.size > INTENT_PAGE_SIZE || rows.any { it !is JsonObject }) return null
    if (action == "batch") {
        val expected = input.getValue("items").jsonArray
        return result.takeIf {
            it.keys == setOf("items") && rows.size == expected.size &&
                rows.indices.all { n -> rows[n].jsonObject.validItem(expected[n].jsonObject, errors = true) }
        }
    }
    if (result.keys != setOf("items", "total", "hasMore") + (result.keys intersect setOf("next"))) return null
    if (rows.size > (input.integerValue("limit") ?: INTENT_PAGE_SIZE.toLong()) ||
        (result.integerValue("total") ?: -1L) !in rows.size.toLong()..Int.MAX_VALUE.toLong() ||
        rows.any {
            if (action == "handoff_list") !it.jsonObject.handoffItem(null) ||
                ("archived" in input && input["archived"] != it.jsonObject["archived"])
            else !it.jsonObject.validItem(null, errors = false)
        } || !result.flag("hasMore")) return null
    var last = input.stringValue("after")?.lowercase().orEmpty()
    for (item in rows) {
        val id = item.jsonObject.getValue("ref").jsonPrimitive.content.lowercase()
        if (id <= last) return null
        last = id
    }
    if (result["hasMore"] == JsonPrimitive(true)) {
        if (rows.isEmpty() || result.stringValue("next") != last) return null
    } else if ("next" in result) return null
    return result
}
