package me.rerere.rikkahub.data.ai.intelligent

import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.*
import me.rerere.rikkahub.data.model.Conversation

internal data class UiAddress(
    val window: Uuid, val node: Uuid, val message: Uuid, val part: Uuid, val surface: String, val signature: String,
) {
    val slot get() = "$part:$surface:$signature"
    val target get() = "$message:$slot"
}

internal data class UiRevision(val key: String, val values: JsonObject)
internal data class UiAction(
    val address: UiAddress, val before: UiRevision, val values: JsonObject, val submit: String? = null,
)

internal data class UiAmendment(val id: String, val set: JsonObject)
internal typealias UiPatches = Map<String, List<UiAmendment>>

private const val REPLY_LINK = "infoset_ui_reply"

internal fun UiSurface.eventPart(
    address: UiAddress, button: UiNode, values: JsonObject, token: String = Uuid.random().toString(),
): UIMessagePart.Text {
    val event = outbound(button, values)
    val payload = JsonObject(event + ("token" to JsonPrimitive(token)))
    val text = "交互结果\n$payload"
    val link = buildJsonObject {
        put("target", address.target)
        put("token", token)
        put("digest", uiDigest(text))
        put("receive", button.fields["receive"] ?: button.fields["send"] ?: JsonArray(emptyList()))
    }
    return UIMessagePart.Text(text, metadata = buildJsonObject { put(REPLY_LINK, link) })
}

/** Only a selected reply immediately following a real user event may amend its source.
 * Recomputing the projection makes edits, regeneration, hiding and branch selection reversible. */
internal fun Conversation.uiPatches(): UiPatches {
    val result = mutableMapOf<String, MutableList<UiAmendment>>()
    var link: JsonObject? = null
    for (node in messageNodes) {
        val message = node.currentMessage
        val previous = link
        link = null
        if (message.isPermanentlyDeleted || message.isHiddenFromTimeline || message.isContextCheckpoint) continue
        if (message.role == MessageRole.USER) {
            val part = message.parts.singleOrNull() as? UIMessagePart.Text ?: continue
            val ref = part.metadata?.get(REPLY_LINK) as? JsonObject ?: continue
            if (ref.str("digest") == uiDigest(part.text)) link = ref
            continue
        }
        if (previous == null || message.role != MessageRole.ASSISTANT || message.interruption != null) continue
        val target = previous.str("target") ?: continue
        val accepted = (previous["receive"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: continue
        if (target.length > 210 || accepted.size > 12) continue
        val patch = message.parts.filterIsInstance<UIMessagePart.Text>().filter { UI_FENCE in it.text }
            .flatMap { UiStream().read(it.text, false) }.filterIsInstance<UiPiece.Patch>()
            .singleOrNull { it.token == previous.str("token") } ?: continue
        if (patch.set.isEmpty() || !patch.set.keys.all { it in accepted } || patch.set.toString().length > 16384) continue
        val list = result.getOrPut(target) { mutableListOf() }
        list += UiAmendment(uiDigest(message.id.toString() + patch.token + patch.set), patch.set)
    }
    return result
}

internal fun UiSurface.resolve(
    address: UiAddress, saved: Map<String, String>, patches: UiPatches,
): UiRevision {
    fun read(key: String, fallback: JsonObject): JsonObject {
        val raw = saved[key] ?: return fallback
        return runCatching { checked(uiObject(raw)) }.getOrDefault(fallback)
    }
    var key = address.slot
    var values = read(key, initial)
    for (patch in patches[address.target].orEmpty()) {
        val updated = runCatching { apply(values, patch.set) }.getOrNull() ?: continue
        key = address.slot + ":" + uiDigest(key + patch.id)
        values = read(key, updated)
    }
    return UiRevision(key, values)
}

internal data class UiChange(val updated: Conversation, val event: UIMessagePart.Text? = null)

/** Called against the latest selected node inside the session lock. Never replace a stale snapshot wholesale. */
internal fun Conversation.applyUiAction(action: UiAction): UiChange {
    val a = action.address
    require(id == a.window)
    val node = messageNodes.first { it.id == a.node }
    val source = node.currentMessage
    check(source.id == a.message && source.role == MessageRole.ASSISTANT && !source.isPermanentlyDeleted &&
        !source.isHiddenFromTimeline && !source.isContextCheckpoint)
    val part = source.parts.getOrNull(source.partIndexOf(a.part) ?: error("part")) as? UIMessagePart.Text ?: error("text")
    val surface = UiStream().read(part.text, false).filterIsInstance<UiSurface>().single {
        it.complete && it.id == a.surface && it.signature == a.signature
    }
    val current = surface.resolve(a, source.inlineUiState, uiPatches())
    check(current == action.before)
    val values = surface.checked(action.values)
    if (action.submit != null) {
        require(current.values == values)
        val button = surface.nodes.single { it.id == action.submit }
        return UiChange(this, surface.eventPart(a, button, values))
    }
    val snapshots = source.inlineUiState.toMutableMap()
    snapshots[current.key] = values.toString()
    require(snapshots.size <= 128 && snapshots.values.sumOf { it.length } <= 262144)
    return UiChange(upsertMessage(node.id, source.copy(inlineUiState = snapshots)))
}
