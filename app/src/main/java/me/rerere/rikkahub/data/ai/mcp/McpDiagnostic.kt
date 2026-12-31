package me.rerere.rikkahub.data.ai.mcp

import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.sse.SSEClientException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.statement.HttpResponse
import io.ktor.util.AttributeKey
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpError
import io.modelcontextprotocol.kotlin.sdk.types.McpException
import io.modelcontextprotocol.kotlin.sdk.types.RPCError
import kotlinx.serialization.SerializationException
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

internal enum class McpPhase(val label: String) {
    PREPARE("准备连接"), INITIALIZE("连接与握手"), LIST_TOOLS("获取工具列表"),
    OAUTH("OAuth 授权"), RECONNECT("重连"),
}
internal enum class McpTransportKind(val label: String) { SSE("SSE"), HTTP("Streamable HTTP") }
internal val McpServerConfig.transportKind get() = when (this) {
    is McpServerConfig.SseTransportServer -> McpTransportKind.SSE
    is McpServerConfig.StreamableHTTPServer -> McpTransportKind.HTTP
}
internal enum class McpFailureKind(val label: String) {
    AUTH("服务要求身份验证"), FORBIDDEN("服务拒绝访问"), NOT_FOUND("找不到服务入口"),
    RATE_LIMIT("服务暂时限流"), SERVER("服务端出错"), HTTP("HTTP 请求失败"),
    TIMEOUT("请求超时"), DNS("无法解析服务地址"), CONNECT("无法连接服务"),
    TLS("安全连接未建立"), CLOSED("连接已中断"), NETWORK("网络读写失败"),
    PROTOCOL("MCP 协议错误"), UNKNOWN("原因未明"),
}

/**
 * Receipts contain only local enums, numbers and a fresh correlation ID.
 * Do not retain the Throwable: SDK messages/data can contain URLs, bearer tokens and whole bodies.
 */
internal data class McpDiagnostic private constructor(
    val phase: McpPhase,
    val kind: McpFailureKind,
    val transport: McpTransportKind?,
    val httpStatus: Int?,
    val rpcCode: Int?,
    val attempt: Int,
    val id: UUID,
    val timestamp: Long,
) {
    val summary: String get() = "${phase.label}：${kind.label}"
    fun safeText(): String = buildString {
        appendLine("MCP 连接诊断 · ${kind.label}")
        appendLine("阶段：${phase.label}")
        transport?.let { appendLine("传输：${it.label}") }
        appendLine(if (attempt > 0) "重连次数：$attempt" else "首次或手动连接")
        appendLine("HTTP：" + (httpStatus?.toString() ?: "未取得失败状态码"))
        rpcCode?.let { appendLine("MCP / JSON-RPC：$it") }
        appendLine("时间（毫秒）：$timestamp")
        append("诊断编号：$id")
    }

    companion object {
        fun capture(error: Throwable, phase: McpPhase, transport: McpTransportKind? = null,
                    observedHttp: Int? = null, attempt: Int = 0): McpDiagnostic {
            val chain = generateSequence(error) { it.cause }.take(12).toList()
            val status = chain.firstNotNullOfOrNull { cause ->
                when (cause) {
                    is ResponseException -> cause.response.status.value
                    is SSEClientException -> cause.response?.status?.value
                    is StreamableHttpError -> cause.code
                    else -> null
                }?.takeIf { it in 400..599 }
            } ?: observedHttp?.takeIf { it in 400..599 }
            val rpc = chain.filterIsInstance<McpException>().firstOrNull()?.code
            val kind = when {
                status == 401 -> McpFailureKind.AUTH
                status == 403 -> McpFailureKind.FORBIDDEN
                status == 404 -> McpFailureKind.NOT_FOUND
                status == 408 || status == 504 -> McpFailureKind.TIMEOUT
                status == 429 -> McpFailureKind.RATE_LIMIT
                status != null && status >= 500 -> McpFailureKind.SERVER
                status != null -> McpFailureKind.HTTP
                chain.any { it is SocketTimeoutException } || rpc == RPCError.ErrorCode.REQUEST_TIMEOUT -> McpFailureKind.TIMEOUT
                chain.any { it is SSLException } -> McpFailureKind.TLS
                chain.any { it is UnknownHostException } -> McpFailureKind.DNS
                chain.any { it is ConnectException } -> McpFailureKind.CONNECT
                chain.any { it is EOFException } || rpc == RPCError.ErrorCode.CONNECTION_CLOSED -> McpFailureKind.CLOSED
                chain.any { it is IOException } -> McpFailureKind.NETWORK
                rpc != null || chain.any { it is SerializationException || it is StreamableHttpError } -> McpFailureKind.PROTOCOL
                else -> McpFailureKind.UNKNOWN
            }
            return McpDiagnostic(phase, kind, transport, status, rpc, attempt.coerceAtLeast(0), UUID.randomUUID(), System.currentTimeMillis())
        }
    }
}

/** This exception is safe to place in the app diagnostic history. No raw cause/stack/payload. */
internal class SafeMcpDiagnosticException(val receipt: McpDiagnostic) : Exception(receipt.summary)

/** A request-local receipt only for initialize / first tools/list, while the SDK client is
 * not yet available to callers. Different servers/attempts do not share a receipt, and late
 * responses retain their original phase token. A Streamable HTTP optional GET is not a
 * failed initialize POST (for example, 405 legitimately disables the separate SSE stream).
 */
internal class McpSetupTrace(private val kind: McpTransportKind) {
    private data class Ticket(val kind: McpTransportKind) {
        @Volatile var status: Int? = null
    }
    @Volatile private var active: Ticket? = null
    fun begin() { active = Ticket(kind) }
    fun attach(builder: HttpRequestBuilder) { active?.let { builder.attributes.put(ticketKey, it) } }
    fun stop(): Int? = active?.status.also { active = null }
    companion object {
        private val ticketKey = AttributeKey<Ticket>("InfoSET-MCP-setup-receipt")
        fun observe(response: HttpResponse) {
            val request = response.call.request
            val ticket = request.attributes.getOrNull(ticketKey) ?: return
            val method = request.method.value
            if (method != "POST" && !(ticket.kind == McpTransportKind.SSE && method == "GET")) return
            ticket.status = response.status.value.takeIf { it in 400..599 }
        }
    }
}
