package me.rerere.rikkahub.service
import org.junit.Assert.*
import org.junit.Test
class DiagnosticExportTest {
    @Test fun failedEventsSurviveWaitingAndFlexWithoutInventingHttpStatus() {
        val id = "11111111-2222-3333-4444-555555555555/22222222-3333-4444-5555-666666666666"
        fun copy(detail: String) = ChatError(error = IllegalStateException("fixture"),
            runtimeDiagnostic = "operation: CHAT\n#1 $id FAILED failure=UNKNOWN detail=$detail").diagnosticText()
        for (prefix in listOf("OfficialResponsesFailure: ", "DiscountedProcessingException: Flex：")) {
            val report = copy("${prefix}Responses response.failed · invalid_encrypted_content：请求失败。 param=input[401].encrypted_content private")
            assertTrue(report.contains("parent.providerEvent: response.failed"))
            assertTrue(report.contains("parent.providerErrorCode: invalid_encrypted_content"))
            assertTrue(report.contains("parent.providerParam: input[401].encrypted_content"))
            assertFalse(report.contains("httpStatus"))
            assertFalse(report.contains("private"))
        }
        assertTrue(copy("OfficialTextHttpFailure: HTTP 400： 拒绝。 param=top_p").contains("parent.providerParam: top_p"))
        assertFalse(copy("OfficialResponsesFailure: Responses error：请求失败。 param=tools[0].secret").contains("providerParam"))
    }

    @Test fun officialAttemptCopyPreservesKnownCodeNotRawProviderText() {
        val id = "11111111-2222-3333-4444-555555555555/22222222-3333-4444-5555-666666666666"
        val provider = "me.rerere.ai.provider.providers.openai."
        for (receipt in listOf(provider + "OfficialTextHttpFailure: HTTP 429 · rate_limit_exceeded： private-secret", provider + "DiscountedProcessingException: Flex：HTTP 429 · rate_limit_exceeded： private-secret")) {
            val report=ChatError(error=IllegalStateException("fixture"), runtimeDiagnostic="operation: CHAT\n#1 $id FAILED failure=RATE_LIMIT detail=$receipt").diagnosticText()
            assertTrue(report.contains("parent.httpStatus: 429"))
            assertTrue(report.contains("parent.providerErrorCode: rate_limit_exceeded"))
            assertFalse(report.contains("private-secret"))
        }
        assertNull(extractOfficialTextCode(provider + "OfficialTextHttpFailure: HTTP 429 · private_secret： private-message"))
        assertNull(extractOfficialTextCode("HTTP 429 · rate_limit_exceeded： untrusted"))
        val scopeReceipt=provider + "OfficialTextHttpFailure: HTTP 403 · insufficient_permissions： 此密钥缺少 Responses 写入权限（api.responses.write），请由项目管理员确认授权。"
        assertEquals("api.responses.write",extractOfficialMissingScope(scopeReceipt))
        assertNull(extractOfficialMissingScope(scopeReceipt.replace("api.responses.write","private.scope")))
    }

    @Test fun compressionCopyKeepsOnlyControlledReceiptFields() {
        val typed = me.rerere.rikkahub.data.ai.CompressionUnknownDispatchException(
            "preset=abcdef1234567890 call=2 pass=OUTPUT_RETRY inputEstimate=12000 outputLimit=8192 requestedEffort=HIGH context=64000 target=1600 finish=length usage(input=12000,output=8192,reasoning=7000,cache=unknown,write=0,total=20192); calls=call=1 SUMMARY failure=compression_provider IOException network timeout outputLimit=4096 | secret=Bearer bogus-body",
            "compression-fixture",
        )
        val report = ChatError(error = typed, runtimeTaskId = typed.runtimeTaskId).diagnosticText()
        assertTrue(report.contains("runtimeTaskId: compression-fixture"))
        assertTrue(report.contains("inputEstimate=12000"))
        assertTrue(report.contains("outputLimit=8192"))
        assertTrue(report.contains("requestedEffort=HIGH"))
        assertTrue(report.contains("finish=length"))
        assertTrue(report.contains("usage.reasoning=7000"))
        assertTrue(report.contains("usage.cache=unknown"))
        assertTrue(report.contains("usage.write=0"))
        assertTrue(report.contains("pass=SUMMARY"))
        assertTrue(report.contains("failure=network_timeout"))
        assertFalse(report.contains("Bearer"))
        assertFalse(report.contains("bogus-body"))
    }

    @Test fun candidateDiagnosticPreservesMeasuredBudgetsAndHidesRawBody() {
        val id = "11111111-2222-3333-4444-555555555555/22222222-3333-4444-5555-666666666666"
        val report = ChatError(error = IllegalStateException("fixture"),
            runtimeDiagnostic = "operation: COMPRESSION\n#1 $id FAILED failure=UNKNOWN detail=compression_output_truncated inputEstimate=32100 outputLimit=8192 finish=max_tokens usage(input=32100,output=8192,reasoning=8000,cache=0,write=unknown,total=40292) raw=private-prompt").diagnosticText()
        assertTrue(report.contains("compression.parent[#1]"))
        assertTrue(report.contains("outputLimit=8192"))
        assertTrue(report.contains("usage.write=unknown"))
        assertFalse(report.contains("private-prompt"))
    }

    @Test fun rawProviderPayloadDoesNotEscapeSafeCopy() {
        val e = ChatError(error = IllegalStateException("HTTP 429: private-message-secret"),
            runtimeDiagnostic = "operation: COMPRESSION\nstatus: WAITING_MODEL\nwaitingReason: no_available_candidate\n#1 11111111-2222-3333-4444-555555555555/22222222-3333-4444-5555-666666666666 FAILED failure=AUTH detail=Bearer private-message-secret")
        val report = e.diagnosticText()
        assertTrue(report.contains("httpStatus[0]: 429"))
        assertTrue(report.contains("parent.waitingReason: no_available_candidate"))
        assertTrue(report.contains("FAILED failure=AUTH"))
        assertFalse(report.contains("private-message-secret"))
        assertFalse(report.contains("Bearer"))
    }
}
