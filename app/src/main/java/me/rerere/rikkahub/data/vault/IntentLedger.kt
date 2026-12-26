package me.rerere.rikkahub.data.vault

import java.util.UUID
import kotlinx.serialization.json.*

internal class IntentReviewFailure(val code: String) : Exception()

internal data class IntentTaskTarget(val id: String, val createdAt: Long, val occurrence: Long?) {
    fun encode(actor: String) = buildJsonObject {
        put("owner", actor)
        put("id", id)
        put("createdAt", createdAt)
        occurrence?.let { put("occurrence", it) }
    }
}

private fun JsonObject.target(actor: String) = get("intentTask")?.jsonObject?.let {
    check(it.field("owner") == actor)
    IntentTaskTarget(it.field("id"), it.field("createdAt").toLong(), it["occurrence"]?.jsonPrimitive?.long)
}

// Reserve a random public id inside the encrypted INT before attempting the Room insert.
// An interrupted conversion resumes with the same public data and never derives an id from the private ref.
internal data class IntentPromotion(val id: String, val title: String, val createdAt: Long, val zone: String) {
    fun encode() = buildJsonObject {
        put("id", id)
        put("title", title)
        put("createdAt", createdAt)
        put("zone", zone)
    }
}

private fun JsonObject.promotion() = get("intentReservation")?.jsonObject?.let {
    IntentPromotion(it.field("id"), it.field("title"), it.field("createdAt").toLong(), it.field("zone"))
}

internal data class PriorIntent(val plan: JsonObject, val target: IntentTaskTarget?, val promotion: IntentPromotion?)

internal data class IntentRecord(
    val id: UUID,
    val version: Long,
    val created: Long,
    val plan: JsonObject,
    val target: IntentTaskTarget?,
    val reservation: IntentPromotion?,
    val prior: PriorIntent?,
    val receipt: String?,
    val operation: String?,
    val bodyKey: String?,
) {
    val archived get() = plan["archived"] == JsonPrimitive(true)
    val state get() = plan["intentState"]?.jsonPrimitive?.content ?: "PENDING"

    // The one-level undo record only contains the previous controls. No body or diary data.
    fun previous(actor: String, nextVersion: Long) = buildJsonObject {
        put("version", nextVersion)
        put("intentPlan", plan)
        target?.let { put("intentTask", it.encode(actor)) }
        reservation?.let { put("intentReservation", it.encode()) }
    }
}

private fun JsonObject.plan(): JsonObject {
    get("intentPlan")?.let { return it.jsonObject }
    // A local revision always wins over an imported category. Never infer completion from prose.
    if (this["kind"] != JsonPrimitive("INT") || "receipt" !in this) return JsonObject(emptyMap())
    val state = when (this["category"]?.jsonPrimitive?.content) {
        "intent-completed" -> "DONE"
        "intent-superseded" -> "SUPERSEDED"
        "intent-archived" -> "DISMISSED"
        else -> return JsonObject(emptyMap())
    }
    return buildJsonObject { put("intentState", state); put("archived", true) }
}

internal fun JsonObject.asIntent(actor: String, withBodyKey: Boolean = false): IntentRecord {
    val version = field("version").toLong()
    val prior = get("intentPrevious")?.jsonObject?.takeIf { it.field("version").toLong() == version }
    val receipt = get("intentReceipt")?.jsonObject?.takeIf { it.field("version").toLong() == version }
    return IntentRecord(
        UUID.fromString(field("id")), version, field("createdAt").toLong(), plan(), target(actor), promotion(),
        prior?.let { PriorIntent(it.plan(), it.target(actor), it.promotion()) },
        receipt?.field("id"), receipt?.field("operation"),
        if (withBodyKey) journalHash(field("body").trim().replace("\r\n", "\n")) else null,
    )
}

internal val localIntentKeys = setOf(
    "intentPlan", "intentPrevious", "intentReceipt", "intentReservation", "intentTask",
)
