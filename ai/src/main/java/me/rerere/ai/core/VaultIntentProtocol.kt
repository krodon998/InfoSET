package me.rerere.ai.core

import kotlinx.serialization.json.*

const val VAULT_INTENT = "infoset_vault_intent"
private val intentRef = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val publicTaskId = Regex("[A-Za-z0-9._:-]{1,128}")

private fun JsonObject.stringValue(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
private fun JsonObject.integerValue(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull

/** No request field can supply an actor, a title, a note, a category or a body. */
fun validIntentArguments(args: JsonObject): Boolean {
    if (args.stringValue("ref")?.matches(intentRef) != true) return false
    val fields = setOf("action", "ref")
    val action = args.stringValue("action")
    if (action == "status") return args.keys == fields
    if ((args.integerValue("version") ?: 0) <= 0) return false
    return when (action) {
        "link" -> args.keys == fields + "version" + "taskId" &&
            args.stringValue("taskId")?.matches(publicTaskId) == true
        "complete", "reopen", "unlink" -> args.keys == fields + "version"
        else -> false
    }
}

/** Only bounded control data for the selected INT may reach the next live model step. */
internal fun checkedIntentReceipt(input: JsonObject, text: String): JsonObject? {
    if (text.length > 512 || !validIntentArguments(input)) return null
    val result = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
    val keys = setOf("ref", "version", "state")
    if (result["ref"] != input["ref"] || (result.integerValue("version") ?: 0) <= 0) return null
    val state = result.stringValue("state")
    if (state == "UNLINKED") return result.takeIf { it.keys == keys }
    if (result.stringValue("taskId")?.matches(publicTaskId) != true) return null
    if ("taskId" in input && input["taskId"] != result["taskId"]) return null
    if (state in setOf("ARCHIVED", "DELETED", "UNAVAILABLE", "OCCURRENCE_CHANGED")) {
        return result.takeIf { it.keys == keys + "taskId" }
    }
    if (state !in setOf("PENDING", "IN_PROGRESS", "DONE")) return null
    val total = result.integerValue("totalSteps") ?: return null
    val done = result.integerValue("completedSteps") ?: return null
    if (total !in 1L..Int.MAX_VALUE.toLong() || done !in 0L..total) return null
    return result.takeIf { it.keys == keys + setOf("taskId", "completedSteps", "totalSteps") }
}
