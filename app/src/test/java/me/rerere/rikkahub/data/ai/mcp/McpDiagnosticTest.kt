package me.rerere.rikkahub.data.ai.mcp

import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpError
import io.modelcontextprotocol.kotlin.sdk.types.McpException
import io.modelcontextprotocol.kotlin.sdk.types.RPCError
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.diagnosticText
import org.junit.Assert.*
import org.junit.Test
import java.io.EOFException
import java.net.SocketTimeoutException

class McpDiagnosticTest {
    private val secret = "https://private-sentinel.example/p?token=private-sentinel Authorization: Bearer private-sentinel"
    private fun receipt(error: Throwable, status: Int? = null) = McpDiagnostic.capture(
        error, McpPhase.LIST_TOOLS, McpTransportKind.HTTP, status, 2)

    @Test fun protocolAndHttpAreSeparateAndReachTheSharedDiagnosticExport() {
        val failure = McpException(-32601, secret, cause = StreamableHttpError(503, secret))
        val diag = receipt(failure)
        assertEquals(McpFailureKind.SERVER, diag.kind)
        assertEquals(503, diag.httpStatus)
        assertEquals(-32601, diag.rpcCode)
        val exported = ChatError(error = SafeMcpDiagnosticException(diag)).diagnosticText()
        listOf(diag.safeText(), exported).forEach {
            assertTrue(it.contains("获取工具列表") && it.contains("HTTP：503") && it.contains("-32601") && it.contains("重连次数：2"))
            assertFalse(it.contains("sentinel") || it.contains("Bearer"))
        }
    }

    @Test fun onlyTypedMetadataOrThisSetupRequestCanSupplyHttpStatus() {
        val unknown = receipt(IllegalStateException("HTTP 401 $secret"))
        assertNull(unknown.httpStatus)
        assertEquals(McpFailureKind.UNKNOWN, unknown.kind)
        val rpc = receipt(McpException(401, secret))
        assertNull(rpc.httpStatus)
        assertEquals(McpFailureKind.PROTOCOL, rpc.kind)
        assertEquals(McpFailureKind.AUTH, receipt(McpException(-1, secret), 401).kind)
        assertEquals(McpFailureKind.FORBIDDEN, receipt(StreamableHttpError(403, secret)).kind)
        assertNull(receipt(StreamableHttpError(-1, secret)).httpStatus)
    }

    @Test fun rpcNumbersAndQuotedHttpStatusesAreNotOAuthChallenges() {
        val incidental = McpException(401)
        val otherBody = McpException(-32602, "query id 401: missing or invalid title")
        val challenge = McpException(-32009, "Unauthorized: expired")
        assertEquals(false, mcpAuthorizationEvidence(receipt(incidental), incidental))
        assertEquals(false, mcpAuthorizationEvidence(receipt(otherBody), otherBody))
        assertEquals(true, mcpAuthorizationEvidence(receipt(challenge), challenge))
        assertEquals(false, mcpAuthorizationEvidence(receipt(challenge, 503), challenge))
        assertEquals(true, mcpAuthorizationEvidence(receipt(otherBody, 401), otherBody))
    }

    @Test fun wrappedSocketAndProtocolTimeoutDoNotBecomeSpuriousAuthorization() {
        assertEquals(McpFailureKind.TIMEOUT, receipt(RuntimeException("401", SocketTimeoutException(secret))).kind)
        assertEquals(McpFailureKind.TIMEOUT, receipt(McpException(RPCError.ErrorCode.REQUEST_TIMEOUT, secret)).kind)
        assertEquals(McpFailureKind.CLOSED, receipt(RuntimeException("403", EOFException(secret))).kind)
        assertEquals(McpFailureKind.PROTOCOL, receipt(McpException(-32601, secret)).kind)
        assertFalse(receipt(McpException(-32601, secret)).safeText().contains("sentinel"))
    }
}
