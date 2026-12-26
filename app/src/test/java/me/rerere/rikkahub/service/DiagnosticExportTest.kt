package me.rerere.rikkahub.service
import org.junit.Assert.*
import org.junit.Test
class DiagnosticExportTest {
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
