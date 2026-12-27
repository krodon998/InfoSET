package me.rerere.rikkahub.data.ai.mcp

import java.net.URI
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.isPrivateVaultTool
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val MAX_ARGUMENT_BYTES = 4096
internal const val MAX_FIXED_MCP_GRANT_MS = 30L * 24 * 60 * 60 * 1000
internal const val MAX_FIXED_MCP_RECEIPT_CHARS = 2048

/** No credentials are serialized into the scheduling book; only the exact binding digest. */
@Serializable
internal data class FixedMcpReadGrant(
    val serverId: String,
    val serverName: String,
    val toolName: String,
    val binding: String,
    val arguments: JsonObject,
    val purpose: String,
    val expiresAt: Long,
)

@Serializable
internal data class FixedMcpReadReceipt(
    val id: String,
    val occurrence: Long,
    val checkedAt: Long,
    val result: String,
    val preview: String = "",
    val truncated: Boolean = false,
)

internal fun canonicalFixedJson(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(element.toSortedMap().mapValues { canonicalFixedJson(it.value) })
    is JsonArray -> JsonArray(element.map(::canonicalFixedJson))
    else -> element
}

private val blockedWords = setOf("vault", "private", "secret", "password", "credential", "token", "auth",
    "payment", "purchase", "buy", "sell", "trade", "bank", "balance", "order", "checkout", "bet",
    "send", "post", "write", "edit", "delete", "remove", "create", "update", "upload", "download",
    "share", "transfer", "execute", "exec", "shell", "command", "play", "reserve", "book", "diary",
    "email", "mail", "phone", "admin", "billing", "wallet", "key", "login", "file", "path", "url")
private fun tokens(value: String): Set<String> =
    value.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().split(Regex("[^a-z0-9]+")).toSet()

private val readActions = setOf("get", "list", "read", "search", "status", "lookup", "count",
    "overview", "describe", "fetch", "check", "query", "details")

/** Hints are not proof of trust. Only user-opted, already configured HTTPS tools can be selected.
 * Tools with private/financial/mutating names, opaque endpoints, or approval-per-call policy are excluded. */
internal fun fixedMcpReadEligible(config: McpServerConfig, tool: McpTool, requireOptIn: Boolean = true): Boolean {
    val uri = runCatching { URI(config.serverUrl) }.getOrNull() ?: return false
    val host = uri.host ?: return false
    return config is McpServerConfig.StreamableHTTPServer && uri.scheme.equals("https", true) &&
        uri.userInfo == null && !host.equals("localhost", true) && !host.endsWith(".local", true) &&
        !config.isOfficialGitHubMcp() && config.commonOptions.enable &&
        config.commonOptions.name.matches(Regex("[A-Za-z0-9]+")) && tool.enable &&
        !tool.needsApproval && tool.serverDeclaredReadOnly && tool.inputSchema is InputSchema.Obj &&
        !isPrivateVaultTool(tool.name) && tool.name.isNotBlank() &&
        tokens(tool.name + " " + config.commonOptions.name + " " + host + " " + uri.path).none { it in blockedWords } &&
        (!requireOptIn || !tool.fixedReadOptIn.isNullOrBlank())
}

internal fun fixedMcpBinding(config: McpServerConfig, tool: McpTool): String {
    val isolated = config.clone(commonOptions = config.commonOptions.copy(tools = listOf(tool)))
    val encoded = Json.encodeToJsonElement(McpServerConfig.serializer(), isolated)
    // The per-tool random opt-in nonce is never returned by the descriptor. Key the
    // public comparison token so a weak configured credential cannot be guessed offline.
    val nonce = tool.fixedReadOptIn ?: return ""
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(nonce.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(canonicalFixedJson(encoded).toString().toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
}

/** This bounded adapter accepts only schema-described plain scalar/array arguments; no nested replay,
 * credentials, arbitrary URLs, commands, or implicit action selection. */
internal fun fixedMcpArgumentsAllowed(tool: McpTool, args: JsonObject): Boolean {
    val schema = tool.inputSchema as? InputSchema.Obj ?: return false
    if (args.toString().toByteArray(Charsets.UTF_8).size > MAX_ARGUMENT_BYTES || args.size > 20 ||
        !args.keys.containsAll(schema.required.orEmpty()) || args.keys.any { it !in schema.properties }) return false
    for (name in schema.properties.keys) {
        if (name.lowercase() in setOf("action", "operation", "method", "mode")) {
            val value = args[name] as? JsonPrimitive ?: return false
            if (!value.isString || value.content.lowercase() !in readActions) return false
        }
    }
    fun scalar(value: JsonElement, property: JsonObject): Boolean {
        if (value !is JsonPrimitive || value is JsonNull) return false
        val type = (property["type"] as? JsonPrimitive)?.contentOrNull ?: return false
        val matches = when (type) {
            "string" -> value.isString && value.content.length <= 512 &&
                !value.content.contains("://") && !value.content.contains('\u0000')
            "integer" -> !value.isString && value.longOrNull != null
            "number" -> !value.isString && value.doubleOrNull?.isFinite() == true
            "boolean" -> !value.isString && value.booleanOrNull != null
            else -> false
        }
        val choices = property["enum"] as? JsonArray
        return matches && (choices == null || value in choices) && (property["const"] == null || property["const"] == value)
    }
    return args.all { (name, value) ->
        if (tokens(name).any { it in blockedWords }) return@all false
        val property = schema.properties[name] as? JsonObject ?: return@all false
        if (value is JsonArray) {
            val item = property["items"] as? JsonObject ?: return@all false
            property["type"] == JsonPrimitive("array") && value.size <= 16 && value.all { scalar(it, item) }
        } else scalar(value, property)
    }
}

internal fun FixedMcpReadGrant.matches(config: McpServerConfig, tool: McpTool, now: Long): Boolean =
    now < expiresAt && config.id.toString() == serverId && config.commonOptions.name == serverName &&
        tool.name == toolName && fixedMcpReadEligible(config, tool) &&
        fixedMcpBinding(config, tool) == binding && fixedMcpArgumentsAllowed(tool, arguments) &&
        config.commonOptions.oauth.let { it == null || !it.enabled ||
            (it.isAuthorized && (it.expiresAt == 0L || now < it.expiresAt)) }

internal fun fixedMcpResult(id: String, occurrence: Long, now: Long,
    isError: Boolean, text: List<String>, nonText: Boolean): FixedMcpReadReceipt {
    // Do not persist error bodies, files, binary resources or links as executable content.
    if (isError) return FixedMcpReadReceipt(id, occurrence, now, "TOOL_ERROR")
    val preview = StringBuilder()
    var truncated = nonText
    for (part in text) {
        val remaining = MAX_FIXED_MCP_RECEIPT_CHARS - preview.length
        if (remaining <= 0) { truncated = true; break }
        val added = (if (preview.isEmpty()) "" else "\n") + part
        preview.append(added.take(remaining))
        if (added.length > remaining) truncated = true
    }
    return FixedMcpReadReceipt(id, occurrence, now,
        if (preview.isBlank() && nonText) "NON_TEXT" else if (preview.isBlank()) "EMPTY" else "RETURNED",
        preview.toString(), truncated)
}
