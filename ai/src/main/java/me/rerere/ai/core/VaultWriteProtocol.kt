package me.rerere.ai.core

import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart
import java.util.UUID

const val VAULT_APPEND = "infoset_vault_append"

// Only constant, local error descriptions can leave the protected process.
enum class VaultWriteError(val reason: String) {
    INVALID_ARGUMENT("请提供 kind（journal、handoff 或 intent），只传声明的控制参数。"),
    CAPABILITY_MISSING("在星核的权限页开启追加私密记录和写活动账本。"),
    PRIVATE_MODEL_UNAVAILABLE("请选择支持独立私密生成的 HTTPS Chat Completions 模型，检查密钥与连接。"),
    APPROVAL_REQUIRED("回到叙说批准本次写入，或在星核权限页管理日记授权。"),
    VAULT_LOCKED("保险箱尚未解锁或授权已过期，请在前台重新连接。"),
    SOURCE_NOT_AUTHORIZED("先单独授权阅读所选记录，或关闭引用记录。"),
    TIMEOUT("写入超时，请先核对保险箱，勿重复提交。"),
    WRITE_UNCONFIRMED("写入结果待核对，请先查看保险箱，勿重复提交。"),
    REQUEST_CONFLICT("该请求已用于其他操作，请核对请求编号。"),
    CANCEL_REQUESTED("已请求打断，请核对保险箱中的实际结果。");

    fun json(): String = buildJsonObject {
        put("status", if (this@VaultWriteError == CANCEL_REQUESTED) "cancel_requested" else "error")
        put("code", name)
        put("reason", reason)
    }.toString()
}

fun isJournalOnly(args: JsonObject): Boolean =
    args["kind"] == JsonPrimitive("journal") &&
        (args["use_authorized_record"] ?: JsonPrimitive(false)) == JsonPrimitive(false) &&
        validAppendArguments(args)

fun validAppendArguments(args: JsonObject): Boolean {
    val kind = args["kind"] as? JsonPrimitive ?: return false
    val flag = args["use_authorized_record"]
    val id = args["requestId"]
    return kind.isString && kind.content in setOf("journal", "handoff", "intent") &&
        (flag == null || flag == JsonPrimitive(true) || flag == JsonPrimitive(false)) &&
        (id == null || id is JsonPrimitive && id.isString && requestPattern.matches(id.content)) &&
        args.keys.all { it == "kind" || it == "use_authorized_record" || it == "requestId" }
}

private val requestPattern = Regex("[A-Za-z0-9._:-]{1,128}")

fun vaultWriteReceipt(ref: UUID, time: Long): String = buildJsonObject {
    put("status", "written")
    put("ref", ref.toString())
    put("time", time)
}.toString()

internal fun checkedReceipt(text: String?): String? {
    if (text == null || text.length > 200) return null
    val obj = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    val ref = (obj["ref"] as? JsonPrimitive)?.content ?: return null
    val time = (obj["time"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } ?: return null
    val uuid = runCatching { UUID.fromString(ref) }.getOrNull() ?: return null
    return vaultWriteReceipt(uuid, time).takeIf { it == text }
}

internal fun checkedWriteError(text: String?) = VaultWriteError.entries.firstOrNull { it.json() == text }

internal fun UIMessagePart.Tool.isVaultAppend() = (directoryPrivateTarget() ?: toolName) == VAULT_APPEND

internal fun UIMessagePart.Tool.hasValidAppendArguments(): Boolean {
    val obj = directoryInput() ?: return false
    val args = if (toolName == VAULT_APPEND) obj else obj["arguments"] as? JsonObject ?: return false
    return validAppendArguments(args)
}

// Missing requestId means this specific model call. Replaying the same step reuses the same key.
internal fun UIMessagePart.Tool.withWriteId(messageId: String): UIMessagePart.Tool {
    if (!isVaultAppend() || isExecuted) return this
    val obj = directoryInput() ?: return this
    val args = if (toolName == VAULT_APPEND) obj else obj["arguments"] as? JsonObject ?: return this
    if (!validAppendArguments(args) || "requestId" in args) return this
    val id = UUID.nameUUIDFromBytes("$messageId/$toolCallId".toByteArray()).toString()
    val updated = JsonObject(args + ("requestId" to JsonPrimitive(id)))
    return copy(input = (if (toolName ==
        VAULT_APPEND) {
        updated
    } else {
        JsonObject(obj + ("arguments" to updated))
    }).toString())
}
