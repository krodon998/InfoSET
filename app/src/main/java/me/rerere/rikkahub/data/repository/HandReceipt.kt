package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*

internal data class HandObject(
    val ref: ObjectRef,
    val owner: String,
    val actor: String,
    val scope: String,
    val revision: String,
    val actions: List<String>,
    val archived: Boolean,
) {
    fun describe() = buildJsonObject {
        put("appId", ref.sourceAppId)
        put("objectType", ref.objectType)
        put("objectId", ref.objectId)
        put("objectRef", ref.stableKey)
        put("owner", owner)
        put("actor", actor)
        put("scope", scope)
        put("currentRevision", revision)
        put("allowedActions", JsonArray(actions.map(::JsonPrimitive)))
        put("archived", archived)
        put("deleted", false)
        put("locked", true)
    }
}

internal fun handDigest(vararg parts: String) =
    sourceSha256(parts.joinToString("") { "${it.length}:$it" }.toByteArray())

internal fun handIssue(status: String, next: String) = buildJsonObject {
    put("status", status)
    put("next", next)
}
