package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.VAULT_APPEND
import me.rerere.ai.core.VAULT_INTENT
import me.rerere.ai.core.validIntentArguments
import me.rerere.ai.core.VaultWriteError
import me.rerere.ai.core.validAppendArguments

internal fun validSharedStateTarget(args: JsonObject): Boolean {
    if ((args["action"] as? JsonPrimitive)?.content?.trim() == "read_partner") {
        return args.size == 1 && args["action"] == JsonPrimitive("read_partner")
    }
    return args.keys.none { it.lowercase().replace("_", "") in setOf("actor", "actorid", "target", "targetid", "partnerid", "assistantid") }
}

// Validate without coercion. Preserve the original JSON (including nested MCP parameters).
internal fun argumentError(name: String, schema: InputSchema?, args: JsonObject?): String? {
    if (name == VAULT_APPEND && (args == null || !validAppendArguments(args))) {
        return VaultWriteError.INVALID_ARGUMENT.json()
    }
    if (name == VAULT_INTENT && (args == null || !validIntentArguments(args))) {
        return """{"status":"error","code":"INVALID_ARGUMENT","next_step":"describe"}"""
    }
    if (name == "infoset_shared_state" && args != null && !validSharedStateTarget(args)) {
        return """{"status":"error","code":"INVALID_ARGUMENT","next_step":"describe"}"""
    }
    if (name == "infoset_diary" && args != null && !validDiaryRecycleArguments(args)) {
        return """{"status":"error","code":"INVALID_ARGUMENT","next_step":"describe"}"""
    }
    val spec = schema as? InputSchema.Obj
    val key = when {
        args == null -> "arguments"
        spec == null -> return null
        else -> spec.required.orEmpty().firstOrNull { it !in args }
            ?: spec.properties.keys.firstOrNull { field ->
                val rule = spec.properties[field] as? JsonObject
                rule != null && field in args && !matchesRule(args.getValue(field), rule)
            } ?: return null
    }
    return buildJsonObject {
        put("status", "error")
        put("code", "INVALID_ARGUMENT")
        put("field", key)
        put("reason", "请按 describe 返回的参数定义补全或更正该字段。")
    }.toString()
}

// Reject incomplete or mixed deletion requests before asking for a decision.
internal fun validDiaryRecycleArguments(args: JsonObject): Boolean {
    fun uuid(key: String): Boolean {
        val value = (args[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
        return runCatching { java.util.UUID.fromString(value).toString().equals(value, ignoreCase = true) }.getOrDefault(false)
    }
    return when ((args["action"] as? JsonPrimitive)?.content) {
        "delete", "restore" -> {
            val restoring = args["action"] == JsonPrimitive("restore")
            val fields = setOf("action", "segmentId", "version")
            val version = (args["version"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: return false
            args.keys == (if (restoring) fields + "receipt" else fields) &&
                version > 0 && uuid("segmentId") && (!restoring || uuid("receipt"))
        }
        "trash" -> args.keys.all { it in setOf("action", "day", "segmentId", "offset") } &&
            ("segmentId" !in args || uuid("segmentId"))
        else -> "receipt" !in args
    }
}

private fun matchesRule(value: JsonElement, rule: JsonObject): Boolean {
    val primitive = value as? JsonPrimitive
    val number = primitive?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
    fun matchesType(type: String): Boolean = when (type) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> primitive?.isString == true
        "integer" -> number != null && number % 1.0 == 0.0
        "number" -> number != null
        "boolean" -> primitive?.isString == false && primitive.booleanOrNull != null
        "null" -> value == JsonNull
        else -> false
    }
    when (val type = rule["type"]) {
        is JsonPrimitive -> if (!matchesType(type.content)) return false
        is JsonArray -> if (type.none { it is JsonPrimitive && matchesType(it.content) }) return false
        else -> Unit
    }
    (rule["enum"] as? JsonArray)?.let { if (value !in it) return false }
    rule["const"]?.let { if (value != it) return false }
    for (op in listOf("anyOf", "oneOf", "allOf")) {
        val alternatives = rule[op] as? JsonArray ?: continue
        val hits = alternatives.count { it is JsonObject && matchesRule(value, it) }
        if (hits == 0 || op == "oneOf" && hits != 1 || op == "allOf" && hits != alternatives.size) return false
    }
    fun bound(key: String) = (rule[key] as? JsonPrimitive)?.doubleOrNull
    fun within(n: Double, min: String, max: String) =
        n >= (bound(min) ?: Double.NEGATIVE_INFINITY) && n <= (bound(max) ?: Double.POSITIVE_INFINITY)
    if (number != null) {
        if (!within(number, "minimum", "maximum")) return false
        bound("exclusiveMinimum")?.let { if (number <= it) return false }
        bound("exclusiveMaximum")?.let { if (number >= it) return false }
    }
    if (primitive?.isString == true &&
        !within(primitive.content.length.toDouble(), "minLength", "maxLength")) {
        return false
    }
    if (value is JsonArray) {
        if (!within(value.size.toDouble(), "minItems", "maxItems")) return false
        if (rule["uniqueItems"] == JsonPrimitive(true) && value.distinct().size != value.size) return false
        (rule["items"] as? JsonObject)?.let { item -> if (value.any { !matchesRule(it, item) }) return false }
    }
    if (value is JsonObject) {
        val props = rule["properties"] as? JsonObject
        val required = rule["required"] as? JsonArray
        if (required?.any { it !is JsonPrimitive || it.content !in value } == true) return false
        for ((field, item) in value) {
            val sub = props?.get(field) ?: rule["additionalProperties"]
            if (sub == JsonPrimitive(false) || sub is JsonObject && !matchesRule(item, sub)) return false
        }
    }
    return true
}
